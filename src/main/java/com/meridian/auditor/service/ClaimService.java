package com.meridian.auditor.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.meridian.auditor.dto.EmployeeMonthlySummary;
import com.meridian.auditor.dto.ExtractedReceiptData;
import com.meridian.auditor.dto.ExtractedReceiptData.ExtractedLineItem;
import com.meridian.auditor.entity.*;
import com.meridian.auditor.repository.ExpenseClaimRepository;
import com.meridian.auditor.repository.ExpenseLineItemRepository;
import com.meridian.auditor.repository.ReceiptFileRepository;
import com.meridian.auditor.service.ai.GeminiReceiptExtractor;
import com.meridian.auditor.service.ai.GroqReceiptExtractor;
import com.meridian.auditor.service.policy.PolicyAuditEngine;
import com.meridian.auditor.service.policy.PolicyService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
public class ClaimService {

    private final ExpenseClaimRepository claimRepository;
    private final ExpenseLineItemRepository lineItemRepository;
    private final ReceiptFileRepository receiptFileRepository;
    private final GeminiReceiptExtractor geminiExtractor;
    private final GroqReceiptExtractor groqExtractor;
    private final PolicyAuditEngine auditEngine;
    private final PolicyService policyService;
    private final ObjectMapper objectMapper;
    private final Path uploadDir;

    public ClaimService(
            ExpenseClaimRepository claimRepository,
            ExpenseLineItemRepository lineItemRepository,
            ReceiptFileRepository receiptFileRepository,
            GeminiReceiptExtractor geminiExtractor,
            GroqReceiptExtractor groqExtractor,
            PolicyAuditEngine auditEngine,
            PolicyService policyService,
            ObjectMapper objectMapper,
            @Value("${auditor.upload-dir:./uploads}") String uploadDirStr) {
        this.claimRepository = claimRepository;
        this.lineItemRepository = lineItemRepository;
        this.receiptFileRepository = receiptFileRepository;
        this.geminiExtractor = geminiExtractor;
        this.groqExtractor = groqExtractor;
        this.auditEngine = auditEngine;
        this.policyService = policyService;
        this.objectMapper = objectMapper;
        this.uploadDir = Paths.get(uploadDirStr).toAbsolutePath().normalize();
    }

    public List<ExpenseClaim> getClaims(String monthFilter, ClaimStatus statusFilter) {
        List<ExpenseClaim> claims = (monthFilter != null && !monthFilter.isBlank())
                ? claimRepository.findByClaimMonthWithLineItems(monthFilter.trim())
                : claimRepository.findAllWithLineItems();
        if (statusFilter != null) {
            return claims.stream().filter(c -> c.getStatus() == statusFilter).toList();
        }
        return claims;
    }

    @Transactional(readOnly = true)
    public ExpenseClaim getClaim(Long id) {
        ExpenseClaim claim = claimRepository.findByIdWithLineItems(id).orElse(null);
        if (claim != null) {
            claimRepository.findByIdWithReceipts(id).ifPresent(withReceipts ->
                    claim.getReceipts().size());
        }
        return claim;
    }

    public List<String> getAvailableMonths() {
        return claimRepository.findDistinctMonths();
    }

    public Path resolveReceiptPath(String storedFilename) {
        if (storedFilename == null || storedFilename.isBlank() || storedFilename.contains("..")) {
            return null;
        }
        Path candidate = uploadDir.resolve(storedFilename).normalize();
        if (!candidate.startsWith(uploadDir) || !Files.exists(candidate)) {
            return null;
        }
        return candidate;
    }

    public record DemoReceiptInput(String filename, String contentType, byte[] bytes, ExtractedReceiptData extracted) {}

    public record ReceiptPreviewResponse(
            boolean offlineMode,
            boolean duplicateDetected,
            String duplicateMessage,
            String warningMessage,
            String detectedLanguage,
            String translatedNote,
            String suggestedEmployeeName,
            String suggestedCity,
            Integer suggestedNightsCount,
            List<ExtractedLineItem> items,
            Map<String, ExtractedReceiptData> extractedByFileKey
    ) {}

    public ReceiptPreviewResponse previewUploads(List<MultipartFile> files, String employeeNote) throws IOException {
        boolean anyOffline = false;
        boolean duplicateDetected = false;
        List<String> duplicateMessages = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        String detectedLanguage = null;
        String translatedNote = null;
        List<ExtractedLineItem> allItems = new ArrayList<>();
        Map<String, ExtractedReceiptData> extractedByFileKey = new LinkedHashMap<>();
        List<ExpenseClaim> existingClaims = claimRepository.findAllWithLineItems();
        Set<String> batchHashes = new HashSet<>();

        if (files != null) {
            for (MultipartFile file : files) {
                if (file == null || file.isEmpty()) continue;
                byte[] bytes = file.getBytes();
                String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "receipt";
                String hash = sha256(bytes);

                if (!batchHashes.add(hash)) {
                    duplicateDetected = true;
                    duplicateMessages.add("Duplicate bill rejected: '" + originalName + "' appears twice in the same upload.");
                    continue;
                }

                // Check SHA-256 against active claims BEFORE calling AI if exact same file was already submitted
                Optional<String> hashDup = auditEngine.findDuplicateConflictReason(hash, originalName, null, existingClaims);
                if (hashDup.isPresent()) {
                    duplicateDetected = true;
                    duplicateMessages.add(hashDup.get());
                    continue;
                }

                ExtractedReceiptData extracted = extractReceipt(bytes, file.getContentType(), originalName, employeeNote);
                Optional<String> contentDup = auditEngine.findDuplicateConflictReason(hash, originalName, extracted, existingClaims);
                if (contentDup.isPresent()) {
                    duplicateDetected = true;
                    duplicateMessages.add(contentDup.get());
                }

                if (extracted.isOfflineMode()) {
                    anyOffline = true;
                    if (extracted.getWarningMessage() != null && !extracted.getWarningMessage().isBlank()) {
                        warnings.add(extracted.getWarningMessage());
                    }
                } else if (contentDup.isEmpty()) {
                    extractedByFileKey.put(fileCacheKey(originalName, bytes.length), extracted);
                }
                if (detectedLanguage == null && extracted.getDetectedLanguage() != null) {
                    detectedLanguage = extracted.getDetectedLanguage();
                }
                if (translatedNote == null && extracted.getTranslatedNote() != null && !extracted.getTranslatedNote().isBlank()) {
                    translatedNote = extracted.getTranslatedNote();
                }
                if (extracted.getItems() != null) {
                    allItems.addAll(extracted.getItems());
                }
            }
        }

        String suggestedCity = detectCityFromExtractedItems(allItems);
        String suggestedEmployeeName = detectGuestNameFromExtractedItems(allItems);
        Integer suggestedNights = detectNightsFromExtractedItems(allItems);
        String warningMessage = warnings.isEmpty() ? null : String.join(" ", new LinkedHashSet<>(warnings));
        String duplicateMessage = duplicateMessages.isEmpty() ? null : String.join(" ", new LinkedHashSet<>(duplicateMessages));

        return new ReceiptPreviewResponse(
                anyOffline,
                duplicateDetected,
                duplicateMessage,
                warningMessage,
                detectedLanguage,
                translatedNote,
                suggestedEmployeeName.isEmpty() ? null : suggestedEmployeeName,
                suggestedCity.isEmpty() ? null : suggestedCity,
                suggestedNights,
                allItems,
                extractedByFileKey
        );
    }

    private ExtractedReceiptData extractReceipt(byte[] bytes, String contentType, String filename, String employeeNote) {
        return groqExtractor.isConfigured()
                ? groqExtractor.extract(bytes, contentType, filename, employeeNote)
                : geminiExtractor.extract(bytes, contentType, filename, employeeNote);
    }

    @Transactional
    public ExpenseClaim createClaimFromUploads(
            String employeeId,
            String employeeName,
            String businessPurpose,
            String city,
            LocalDate submissionDate,
            Integer nightsCount,
            String employeeNote,
            List<MultipartFile> files,
            boolean addNoReceiptItem,
            String noReceiptDesc,
            BigDecimal noReceiptAmount,
            LocalDate noReceiptDate,
            String noReceiptCategory
    ) throws IOException {
        return createClaimFromUploads(
                employeeId, employeeName, businessPurpose, city, submissionDate, nightsCount, employeeNote,
                files, addNoReceiptItem, noReceiptDesc, noReceiptAmount, noReceiptDate, noReceiptCategory, null
        );
    }

    @Transactional
    public ExpenseClaim createClaimFromUploads(
            String employeeId,
            String employeeName,
            String businessPurpose,
            String city,
            LocalDate submissionDate,
            Integer nightsCount,
            String employeeNote,
            List<MultipartFile> files,
            boolean addNoReceiptItem,
            String noReceiptDesc,
            BigDecimal noReceiptAmount,
            LocalDate noReceiptDate,
            String noReceiptCategory,
            String prefetchedExtractionsJson
    ) throws IOException {
        Map<String, ExtractedReceiptData> prefetched = parsePrefetchedExtractions(prefetchedExtractionsJson);
        List<ExpenseClaim> existingClaims = claimRepository.findAllWithLineItems();
        Set<String> batchHashes = new HashSet<>();
        List<DemoReceiptInput> inputs = new ArrayList<>();
        if (files != null) {
            for (MultipartFile file : files) {
                if (file == null || file.isEmpty()) continue;
                byte[] bytes = file.getBytes();
                String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "receipt";
                String hash = sha256(bytes);

                if (!batchHashes.add(hash)) {
                    throw new IllegalArgumentException("Duplicate bill rejected: '" + originalName
                            + "' was selected twice in the same upload. Review Queue was not updated.");
                }
                Optional<String> hashDup = auditEngine.findDuplicateConflictReason(hash, originalName, null, existingClaims);
                if (hashDup.isPresent()) {
                    throw new IllegalArgumentException(hashDup.get());
                }

                ExtractedReceiptData cached = prefetched.get(fileCacheKey(originalName, bytes.length));
                ExtractedReceiptData extracted = (cached != null && !cached.isOfflineMode())
                        ? cached
                        : extractReceipt(bytes, file.getContentType(), originalName, employeeNote);

                Optional<String> contentDup = auditEngine.findDuplicateConflictReason(hash, originalName, extracted, existingClaims);
                if (contentDup.isPresent()) {
                    throw new IllegalArgumentException(contentDup.get());
                }

                inputs.add(new DemoReceiptInput(originalName, file.getContentType(), bytes, extracted));
            }
        }
        return createClaimInternal(
                employeeId, employeeName, businessPurpose, city, submissionDate, nightsCount, employeeNote,
                inputs, false, addNoReceiptItem, noReceiptDesc, noReceiptAmount, noReceiptDate, noReceiptCategory
        );
    }

    private static String fileCacheKey(String filename, int size) {
        return (filename != null ? filename : "receipt") + ":" + size;
    }

    private Map<String, ExtractedReceiptData> parsePrefetchedExtractions(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(
                    json,
                    objectMapper.getTypeFactory().constructMapType(LinkedHashMap.class, String.class, ExtractedReceiptData.class)
            );
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    @Transactional
    public ExpenseClaim createDemoClaim(
            String employeeId,
            String employeeName,
            String businessPurpose,
            String city,
            LocalDate submissionDate,
            Integer nightsCount,
            String employeeNote,
            List<DemoReceiptInput> demoReceipts,
            boolean addNoReceiptItem,
            String noReceiptDesc,
            BigDecimal noReceiptAmount,
            LocalDate noReceiptDate,
            String noReceiptCategory
    ) throws IOException {
        return createClaimInternal(
                employeeId, employeeName, businessPurpose, city, submissionDate, nightsCount, employeeNote,
                demoReceipts, true, addNoReceiptItem, noReceiptDesc, noReceiptAmount, noReceiptDate, noReceiptCategory
        );
    }

    private ExpenseClaim createClaimInternal(
            String employeeId,
            String employeeName,
            String businessPurpose,
            String city,
            LocalDate submissionDate,
            Integer nightsCount,
            String employeeNote,
            List<DemoReceiptInput> receipts,
            boolean demoData,
            boolean addNoReceiptItem,
            String noReceiptDesc,
            BigDecimal noReceiptAmount,
            LocalDate noReceiptDate,
            String noReceiptCategory
    ) throws IOException {
        Files.createDirectories(uploadDir);

        ExpenseClaim claim = new ExpenseClaim();
        claim.setEmployeeId(employeeId != null && !employeeId.isBlank() ? employeeId.trim() : "EMP-AUTO");
        claim.setEmployeeName(employeeName != null ? employeeName.trim() : "");
        claim.setBusinessPurpose(businessPurpose != null ? businessPurpose.trim() : null);
        claim.setCity(city != null ? city.trim() : "");
        LocalDate subDate = submissionDate != null ? submissionDate : LocalDate.now();
        claim.setSubmissionDate(subDate);
        claim.setClaimMonth(subDate.format(DateTimeFormatter.ofPattern("yyyy-MM")));
        claim.setNightsCount(nightsCount != null && nightsCount > 0 ? nightsCount : 1);
        claim.setEmployeeNote(employeeNote);
        claim.setDemoData(demoData);
        claim.setCityTier(policyService.resolveCityTier(city, policyService.getSettings()));

        List<String> translatedNotes = new ArrayList<>();
        Set<String> extractionWarnings = new LinkedHashSet<>();

        if (receipts != null) {
            for (DemoReceiptInput input : receipts) {
                String originalName = input.filename() != null ? input.filename() : "receipt";
                String storedName = UUID.randomUUID() + "_" + originalName.replaceAll("[^a-zA-Z0-9._-]", "_");
                Files.write(uploadDir.resolve(storedName), input.bytes());

                ReceiptFile rf = new ReceiptFile();
                rf.setClaim(claim);
                rf.setOriginalFilename(originalName);
                rf.setStoredFilename(storedName);
                rf.setContentType(input.contentType());
                rf.setSha256Hash(sha256(input.bytes()));

                ExtractedReceiptData extracted = input.extracted();
                rf.setDetectedLanguage(extracted.getDetectedLanguage());
                rf.setOfflineFallback(extracted.isOfflineMode());
                rf.setExtractionWarning(extracted.getWarningMessage());
                rf.setRawAiJson(objectMapper.writeValueAsString(extracted));
                if (extracted.isOfflineMode()) {
                    claim.setOfflineFallback(true);
                    if (extracted.getWarningMessage() != null && !extracted.getWarningMessage().isBlank()) {
                        extractionWarnings.add(extracted.getWarningMessage());
                    }
                }
                if (extracted.getTranslatedNote() != null && !extracted.getTranslatedNote().isBlank()) {
                    translatedNotes.add(extracted.getTranslatedNote());
                }
                claim.getReceipts().add(rf);

                for (ExtractedLineItem dto : extracted.getItems()) {
                    claim.getLineItems().add(toEntity(claim, rf, dto));
                }
            }
        }

        if (addNoReceiptItem && (noReceiptAmount != null || (noReceiptDesc != null && !noReceiptDesc.isBlank()))) {
            ExpenseLineItem manual = new ExpenseLineItem();
            manual.setClaim(claim);
            manual.setHasReceipt(false);
            manual.setVendorName("Cash / No Receipt Expense");
            manual.setDescription(noReceiptDesc);
            manual.setExpenseDate(noReceiptDate != null ? noReceiptDate : subDate);
            manual.setAmountInclGst(noReceiptAmount);
            manual.setAmountInFigures(noReceiptAmount);
            manual.setCategory(parseCategory(noReceiptCategory));
            claim.getLineItems().add(manual);
        }

        if (!translatedNotes.isEmpty()) {
            claim.setTranslatedNote(translatedNotes.get(0));
        }
        if (claim.getCity().isBlank()) {
            String detectedCity = detectCityFromLineItems(claim.getLineItems());
            if (!detectedCity.isEmpty()) {
                claim.setCity(detectedCity);
                claim.setCityTier(policyService.resolveCityTier(detectedCity, policyService.getSettings()));
            }
        }
        if (claim.getEmployeeName().isBlank()) {
            String detectedGuest = detectGuestNameFromLineItems(claim.getLineItems());
            claim.setEmployeeName(!detectedGuest.isEmpty() ? detectedGuest : claim.getEmployeeId());
        }
        if (nightsCount == null || nightsCount <= 1) {
            Integer detectedNights = detectNightsFromReceipts(receipts);
            if (detectedNights != null && detectedNights > 1) {
                claim.setNightsCount(detectedNights);
            }
        }
        if (!extractionWarnings.isEmpty()) {
            claim.setExtractionWarning(String.join(" ", extractionWarnings));
        }

        ExpenseClaim saved = claimRepository.save(claim);
        auditEngine.auditAllClaims();
        return saved;
    }

    @Transactional
    public void updateLineItem(
            Long claimId,
            Long lineId,
            String vendorName,
            String vendorCity,
            String billNumber,
            LocalDate expenseDate,
            ExpenseCategory category,
            String description,
            BigDecimal amountExclGst,
            BigDecimal gstAmount,
            BigDecimal amountInclGst,
            Boolean includesBreakfast,
            Boolean isBreakfastMeal,
            Boolean companyGstinPresent,
            Boolean employeeNameOnInvoice,
            String guestNameOnInvoice,
            Integer attendeeCount,
            String attendeeNames,
            String travelMode,
            String travelClass,
            String priorApprovalRef,
            String businessPurpose
    ) {
        ExpenseClaim claim = claimRepository.findByIdWithLineItems(claimId).orElse(null);
        if (claim == null) return;

        if (businessPurpose != null && !businessPurpose.isBlank()) {
            claim.setBusinessPurpose(businessPurpose.trim());
        }

        for (ExpenseLineItem item : claim.getLineItems()) {
            if (Objects.equals(item.getId(), lineId)) {
                item.setVendorName(vendorName);
                item.setVendorCity(vendorCity);
                item.setBillNumber(billNumber);
                item.setExpenseDate(expenseDate);
                if (category != null) item.setCategory(category);
                item.setDescription(description);
                item.setAmountExclGst(amountExclGst);
                item.setGstAmount(gstAmount);
                item.setAmountInclGst(amountInclGst);
                item.setAmountInFigures(amountInclGst);
                item.setAmountInWords(null); // Resolved via finance edit
                item.setIncludesBreakfast(Boolean.TRUE.equals(includesBreakfast));
                item.setIsBreakfastMeal(Boolean.TRUE.equals(isBreakfastMeal));
                item.setCompanyGstinPresent(Boolean.TRUE.equals(companyGstinPresent));
                item.setEmployeeNameOnInvoice(Boolean.TRUE.equals(employeeNameOnInvoice));
                item.setGuestNameOnInvoice(guestNameOnInvoice);
                item.setAttendeeCount(attendeeCount);
                item.setAttendeeNames(attendeeNames);
                item.setTravelMode(travelMode);
                item.setTravelClass(travelClass);
                item.setPriorApprovalRef(priorApprovalRef);
                item.setUnreadableFields(null);
                item.setUserEdited(true);
                if ((claim.getCity() == null || claim.getCity().isBlank()) && vendorCity != null && !vendorCity.isBlank()) {
                    claim.setCity(vendorCity.trim());
                }
                break;
            }
        }
        claimRepository.save(claim);
        auditEngine.auditAllClaims();
    }

    @Transactional
    public String decideClaim(Long claimId, ClaimStatus newStatus, String reviewerNote, boolean financeHeadSignoff) {
        ExpenseClaim claim = claimRepository.findByIdWithLineItems(claimId).orElse(null);
        if (claim == null) {
            return "Claim #" + claimId + " not found.";
        }
        if (newStatus == ClaimStatus.APPROVED) {
            boolean hasNeedsInfo = claim.getLineItems().stream()
                    .anyMatch(l -> l.getAuditOutcome() == AuditOutcome.NEEDS_INFO);
            if (hasNeedsInfo) {
                return "Cannot approve Claim #" + claimId + " while line items are marked Needs info. Resolve them on Inspect & Edit Receipts or click Request Info / Reject.";
            }
            if (claim.isRequiresFinanceHead() && !financeHeadSignoff) {
                return "Claim #" + claimId + " exceeds the ₹25,000/month cap (P12). Check 'Finance Head Sign-off' before approving.";
            }
        }
        claim.setStatus(newStatus);
        claim.setReviewerNote(reviewerNote);
        if (newStatus == ClaimStatus.REJECTED) {
            claim.setTotalApproved(BigDecimal.ZERO);
            for (ExpenseLineItem l : claim.getLineItems()) {
                l.setApprovedAmount(BigDecimal.ZERO);
            }
            claimRepository.save(claim);
            auditEngine.auditAllClaims();
            return null;
        }
        claimRepository.save(claim);
        return null;
    }

    @Transactional
    public void deleteClaim(Long claimId) {
        claimRepository.deleteById(claimId);
        auditEngine.auditAllClaims();
    }

    public List<EmployeeMonthlySummary> getMonthlySummaries(String month) {
        List<ExpenseClaim> claims = getClaims(month, null);
        Map<String, EmployeeMonthlySummary> map = new LinkedHashMap<>();

        for (ExpenseClaim c : claims) {
            String key = c.getEmployeeId() + "|" + c.getClaimMonth();
            EmployeeMonthlySummary summary = map.computeIfAbsent(key, k -> new EmployeeMonthlySummary(
                    c.getEmployeeId(), c.getEmployeeName(), c.getClaimMonth(),
                    0, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, ""
            ));
            summary.setClaimCount(summary.getClaimCount() + 1);
            summary.setLineCount(summary.getLineCount() + c.getLineItems().size());
            long flagged = c.getLineItems().stream()
                    .filter(l -> l.getAuditOutcome() != AuditOutcome.WITHIN_POLICY)
                    .count();
            summary.setFlaggedCount(summary.getFlaggedCount() + (int) flagged);
            summary.setTotalClaimed(summary.getTotalClaimed().add(c.getTotalClaimed() != null ? c.getTotalClaimed() : BigDecimal.ZERO));
            BigDecimal eligible = (c.getStatus() == ClaimStatus.REJECTED || c.getTotalApproved() == null)
                    ? BigDecimal.ZERO
                    : c.getTotalApproved();
            summary.setTotalEligible(summary.getTotalEligible().add(eligible));
            if (c.getStatus() == ClaimStatus.APPROVED && c.getTotalApproved() != null) {
                summary.setTotalApproved(summary.getTotalApproved().add(c.getTotalApproved()));
            }
            if (c.isRequiresFinanceHead()) {
                summary.setRequiresFinanceHead(true);
            }
        }

        for (EmployeeMonthlySummary s : map.values()) {
            s.setApprovalSummary(s.isRequiresFinanceHead() ? "Manager + Finance Head" : "Manager Approval");
        }
        return new ArrayList<>(map.values());
    }

    private ExpenseLineItem toEntity(ExpenseClaim claim, ReceiptFile rf, ExtractedLineItem dto) {
        ExpenseLineItem item = new ExpenseLineItem();
        item.setClaim(claim);
        item.setReceiptFile(rf);
        item.setVendorName(dto.getVendorName());
        item.setVendorCity(dto.getVendorCity());
        item.setBillNumber(dto.getBillNumber());
        if (dto.getExpenseDate() != null && !dto.getExpenseDate().isBlank()) {
            try {
                item.setExpenseDate(LocalDate.parse(dto.getExpenseDate().trim()));
            } catch (Exception ignored) {
            }
        }
        item.setCategory(parseCategory(dto.getCategory()));
        item.setDescription(dto.getDescription());
        item.setAmountExclGst(dto.getAmountExclGst());
        item.setGstAmount(dto.getGstAmount());
        item.setAmountInclGst(dto.getAmountInclGst());
        item.setAmountInFigures(dto.getAmountInFigures());
        item.setAmountInWords(dto.getAmountInWords());
        item.setAmountInWordsText(dto.getAmountInWordsText());
        item.setIncludesBreakfast(Boolean.TRUE.equals(dto.getIncludesBreakfast()));
        item.setIsBreakfastMeal(Boolean.TRUE.equals(dto.getIsBreakfastMeal()));
        item.setCompanyGstinPresent(Boolean.TRUE.equals(dto.getCompanyGstinPresent()));
        item.setEmployeeNameOnInvoice(Boolean.TRUE.equals(dto.getEmployeeNameOnInvoice()));
        item.setGuestNameOnInvoice(dto.getGuestNameOnInvoice());
        item.setAttendeeCount(dto.getAttendeeCount());
        item.setAttendeeNames(dto.getAttendeeNames());
        item.setTravelMode(dto.getTravelMode());
        item.setTravelClass(dto.getTravelClass());
        item.setPriorApprovalRef(dto.getPriorApprovalRef());
        item.setAiConfidence(dto.getConfidence());
        item.setHasReceipt(true);
        if (dto.getUnreadableFields() != null && !dto.getUnreadableFields().isEmpty()) {
            item.setUnreadableFields(String.join(", ", dto.getUnreadableFields()));
        }
        return item;
    }

    private String detectCityFromLineItems(List<ExpenseLineItem> items) {
        String fallback = "";
        for (ExpenseLineItem item : items) {
            if (item.getVendorCity() != null && !item.getVendorCity().isBlank()) {
                String trimmed = item.getVendorCity().trim();
                if (item.getCategory() != ExpenseCategory.INTERCITY_TRAVEL) {
                    return trimmed;
                }
                if (fallback.isEmpty()) {
                    fallback = trimmed;
                }
            }
        }
        return fallback;
    }

    private String detectGuestNameFromLineItems(List<ExpenseLineItem> items) {
        for (ExpenseLineItem item : items) {
            if (item.getGuestNameOnInvoice() != null && !item.getGuestNameOnInvoice().isBlank()) {
                return item.getGuestNameOnInvoice().trim();
            }
        }
        return "";
    }

    private Integer detectNightsFromReceipts(List<DemoReceiptInput> receipts) {
        if (receipts == null) return null;
        for (DemoReceiptInput input : receipts) {
            if (input.extracted() == null || input.extracted().getItems() == null) continue;
            for (ExtractedLineItem dto : input.extracted().getItems()) {
                if (dto.getNightsCount() != null && dto.getNightsCount() > 0) {
                    return dto.getNightsCount();
                }
            }
        }
        return null;
    }

    private String detectCityFromExtractedItems(List<ExtractedLineItem> items) {
        String fallback = "";
        for (ExtractedLineItem item : items) {
            if (item.getVendorCity() != null && !item.getVendorCity().isBlank()) {
                String trimmed = item.getVendorCity().trim();
                if (!"INTERCITY_TRAVEL".equalsIgnoreCase(item.getCategory())) {
                    return trimmed;
                }
                if (fallback.isEmpty()) {
                    fallback = trimmed;
                }
            }
        }
        return fallback;
    }

    private String detectGuestNameFromExtractedItems(List<ExtractedLineItem> items) {
        for (ExtractedLineItem item : items) {
            if (item.getGuestNameOnInvoice() != null && !item.getGuestNameOnInvoice().isBlank()) {
                return item.getGuestNameOnInvoice().trim();
            }
        }
        return "";
    }

    private Integer detectNightsFromExtractedItems(List<ExtractedLineItem> items) {
        for (ExtractedLineItem item : items) {
            if (item.getNightsCount() != null && item.getNightsCount() > 0) {
                return item.getNightsCount();
            }
        }
        return null;
    }

    private ExpenseCategory parseCategory(String raw) {
        if (raw == null || raw.isBlank()) return ExpenseCategory.OTHER;
        try {
            return ExpenseCategory.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return ExpenseCategory.OTHER;
        }
    }

    private String sha256(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return UUID.randomUUID().toString();
        }
    }
}
