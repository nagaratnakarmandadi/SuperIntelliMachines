package com.meridian.auditor.service.policy;

import com.meridian.auditor.entity.*;
import com.meridian.auditor.repository.ExpenseClaimRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class PolicyAuditEngine {

    private final ExpenseClaimRepository claimRepository;
    private final PolicyService policyService;

    public PolicyAuditEngine(ExpenseClaimRepository claimRepository, PolicyService policyService) {
        this.claimRepository = claimRepository;
        this.policyService = policyService;
    }

    @Transactional
    public void auditAllClaims() {
        PolicySettings settings = policyService.getSettings();
        List<DynamicRule> dynamicRules = policyService.getEnabledRules();
        List<ExpenseClaim> claims = claimRepository.findAllWithLineItems();
        claims.sort(Comparator.comparing(ExpenseClaim::getId));

        auditClaimsInMemory(claims, settings, dynamicRules);
        claimRepository.saveAll(claims);
    }

    /**
     * Pure deterministic policy evaluation across all claims (month-wide memory).
     * Package-visible / public so unit tests can run it directly with zero DB setup if desired.
     */
    public void auditClaimsInMemory(List<ExpenseClaim> claims, PolicySettings settings, List<DynamicRule> dynamicRules) {
        // Track duplicates across ALL claims
        Map<String, ExpenseLineItem> seenFileHashes = new HashMap<>();
        Map<String, ExpenseLineItem> seenBillNumbers = new HashMap<>();
        Map<String, ExpenseLineItem> seenVendorDateAmount = new HashMap<>();

        // Month-wide employee memory
        Map<String, Set<LocalDate>> hotelBreakfastDatesByEmp = new HashMap<>();
        Map<String, BigDecimal> dailyMealTotals = new HashMap<>();
        Map<String, BigDecimal> dailyLocalTravelTotals = new HashMap<>();
        Map<String, BigDecimal> dailyLaundryTotals = new HashMap<>();
        Map<String, BigDecimal> monthlyNoReceiptTotals = new HashMap<>();
        Map<String, BigDecimal> monthlyClaimedTotalsByEmp = new HashMap<>();

        // Pre-pass 1: Resolve city tiers, employee monthly totals, and hotel breakfast dates
        for (ExpenseClaim claim : claims) {
            claim.setCityTier(policyService.resolveCityTier(claim.getCity(), settings));
            String empMonthKey = empMonthKey(claim);
            BigDecimal claimSum = BigDecimal.ZERO;

            for (ExpenseLineItem item : claim.getLineItems()) {
                BigDecimal amt = effectiveAmount(item);
                if (amt != null) {
                    claimSum = claimSum.add(amt);
                }
                if (item.getCategory() == ExpenseCategory.HOTEL
                        && Boolean.TRUE.equals(item.getIncludesBreakfast())
                        && item.getExpenseDate() != null) {
                    int nights = claim.getNightsCount() != null && claim.getNightsCount() > 0 ? claim.getNightsCount() : 1;
                    Set<LocalDate> dates = hotelBreakfastDatesByEmp.computeIfAbsent(empKey(claim), k -> new HashSet<>());
                    for (int n = 0; n < nights; n++) {
                        dates.add(item.getExpenseDate().plusDays(n));
                    }
                }
            }
            claim.setTotalClaimed(claimSum.setScale(2, RoundingMode.HALF_UP));
            monthlyClaimedTotalsByEmp.merge(empMonthKey, claimSum, BigDecimal::add);
        }

        // Pre-pass 2: Evaluate every line item deterministically in order
        for (ExpenseClaim claim : claims) {
            BigDecimal approvedClaimTotal = BigDecimal.ZERO;
            boolean anyNeedsInfo = false;

            for (ExpenseLineItem item : claim.getLineItems()) {
                evaluateLineItem(
                        claim, item, settings, dynamicRules,
                        seenFileHashes, seenBillNumbers, seenVendorDateAmount,
                        hotelBreakfastDatesByEmp, dailyMealTotals, dailyLocalTravelTotals,
                        dailyLaundryTotals, monthlyNoReceiptTotals
                );

                if (item.getApprovedAmount() != null) {
                    approvedClaimTotal = approvedClaimTotal.add(item.getApprovedAmount());
                }
                if (item.getAuditOutcome() == AuditOutcome.NEEDS_INFO) {
                    anyNeedsInfo = true;
                }
            }

            claim.setTotalApproved(approvedClaimTotal.setScale(2, RoundingMode.HALF_UP));
            claim.setRequiresManagerApproval(true);
            BigDecimal empMonthClaimed = monthlyClaimedTotalsByEmp.getOrDefault(empMonthKey(claim), BigDecimal.ZERO);
            claim.setRequiresFinanceHead(empMonthClaimed.compareTo(settings.getFinanceHeadMonthlyThreshold()) > 0);

            // Only auto-adjust status if not already manually decided by finance
            if (claim.getStatus() != ClaimStatus.APPROVED && claim.getStatus() != ClaimStatus.REJECTED) {
                claim.setStatus(anyNeedsInfo ? ClaimStatus.NEEDS_INFO : ClaimStatus.PENDING_REVIEW);
            }
        }
    }

    private void evaluateLineItem(
            ExpenseClaim claim,
            ExpenseLineItem item,
            PolicySettings settings,
            List<DynamicRule> dynamicRules,
            Map<String, ExpenseLineItem> seenFileHashes,
            Map<String, ExpenseLineItem> seenBillNumbers,
            Map<String, ExpenseLineItem> seenVendorDateAmount,
            Map<String, Set<LocalDate>> hotelBreakfastDatesByEmp,
            Map<String, BigDecimal> dailyMealTotals,
            Map<String, BigDecimal> dailyLocalTravelTotals,
            Map<String, BigDecimal> dailyLaundryTotals,
            Map<String, BigDecimal> monthlyNoReceiptTotals
    ) {
        item.setDuplicateOfLineId(null);
        item.setDuplicateOfClaimId(null);

        // 1. P9 Non-reimbursable check (alcohol, tobacco, minibar, fines, personal)
        String nonReimbursableMatch = findNonReimbursableKeyword(item, settings);
        if (item.getCategory() == ExpenseCategory.ALCOHOL_TOBACCO_PERSONAL || nonReimbursableMatch != null) {
            String detail = nonReimbursableMatch != null
                    ? "Contains non-reimbursable item ('" + nonReimbursableMatch + "')"
                    : "Category marked non-reimbursable";
            setOutcome(item, AuditOutcome.NOT_REIMBURSABLE, "P9: " + detail + ".", BigDecimal.ZERO);
            return;
        }

        // 2. P10 Duplicate checks (same receipt image uploaded twice, same bill number, or same vendor+date+amount)
        ExpenseLineItem dupMatch = checkDuplicates(claim, item, seenFileHashes, seenBillNumbers, seenVendorDateAmount);
        if (dupMatch != null) {
            item.setDuplicateOfLineId(dupMatch.getId());
            item.setDuplicateOfClaimId(dupMatch.getClaim() != null ? dupMatch.getClaim().getId() : null);
            String ref = item.getDuplicateOfClaimId() != null ? "Claim #" + item.getDuplicateOfClaimId() : "an earlier claim";
            setOutcome(item, AuditOutcome.POSSIBLE_DUPLICATE,
                    "P10: Matches an already submitted bill in " + ref + " (same file, bill number, or vendor/date/amount).",
                    BigDecimal.ZERO);
            return;
        }

        // 3. Unreadable / missing core data or amount words != figures
        if (item.getUnreadableFields() != null && !item.getUnreadableFields().isBlank() && !Boolean.TRUE.equals(item.getUserEdited())) {
            setOutcome(item, AuditOutcome.NEEDS_INFO,
                    "Unreadable or blurry fields detected (" + item.getUnreadableFields() + "). Please clarify or edit.",
                    BigDecimal.ZERO);
            return;
        }

        BigDecimal amount = effectiveAmount(item);
        if (amount == null || item.getExpenseDate() == null || isBlank(item.getVendorName())) {
            List<String> missing = new ArrayList<>();
            if (isBlank(item.getVendorName())) missing.add("vendor");
            if (item.getExpenseDate() == null) missing.add("date");
            if (amount == null) missing.add("amount");
            setOutcome(item, AuditOutcome.NEEDS_INFO,
                    "Missing required receipt details: " + String.join(", ", missing) + ".",
                    BigDecimal.ZERO);
            return;
        }

        if (item.getAmountInWords() != null && item.getAmountInFigures() != null
                && item.getAmountInWords().compareTo(item.getAmountInFigures()) != 0) {
            setOutcome(item, AuditOutcome.NEEDS_INFO,
                    "Amount in words (₹" + item.getAmountInWords() + ") does not match figures (₹" + item.getAmountInFigures() + ").",
                    BigDecimal.ZERO);
            return;
        }

        // 4. P11 Business purpose required on claim
        if (isBlank(claim.getBusinessPurpose())) {
            setOutcome(item, AuditOutcome.NEEDS_INFO,
                    "P11: Claim must name a trip, client, or project.",
                    BigDecimal.ZERO);
            return;
        }

        // 5. P2 Receipt requirement
        if (Boolean.FALSE.equals(item.getHasReceipt())) {
            if (amount.compareTo(settings.getNoReceiptItemLimit()) > 0) {
                setOutcome(item, AuditOutcome.NEEDS_INFO,
                        "P2: Receipt required for expenses above ₹" + settings.getNoReceiptItemLimit() + ".",
                        BigDecimal.ZERO);
                return;
            }
            String empMonth = empMonthKey(claim);
            BigDecimal prevNoReceipt = monthlyNoReceiptTotals.getOrDefault(empMonth, BigDecimal.ZERO);
            BigDecimal newNoReceipt = prevNoReceipt.add(amount);
            monthlyNoReceiptTotals.put(empMonth, newNoReceipt);
            if (newNoReceipt.compareTo(settings.getNoReceiptMonthlyCap()) > 0) {
                BigDecimal allowed = settings.getNoReceiptMonthlyCap().subtract(prevNoReceipt).max(BigDecimal.ZERO);
                setOutcome(item, AuditOutcome.OVER_LIMIT,
                        "P2: No-receipt monthly total ₹" + newNoReceipt + " exceeds ₹" + settings.getNoReceiptMonthlyCap() + " cap.",
                        allowed);
                return;
            }
        }

        // 6. P1 Submission window (30 days)
        if (claim.getSubmissionDate() != null) {
            long days = ChronoUnit.DAYS.between(item.getExpenseDate(), claim.getSubmissionDate());
            if (days > settings.getSubmissionWindowDays()) {
                setOutcome(item, AuditOutcome.NEEDS_INFO,
                        "P1: Submitted " + days + " days after expense date (window is " + settings.getSubmissionWindowDays() + " days); needs manager approval.",
                        BigDecimal.ZERO);
                return;
            }
        }

        // 7. Category-specific rules (P3–P8)
        if (!evaluateCategoryRule(claim, item, amount, settings, hotelBreakfastDatesByEmp, dailyMealTotals, dailyLocalTravelTotals, dailyLaundryTotals)) {
            return;
        }

        // 8. Dynamic custom rules added in Policy Studio
        for (DynamicRule rule : dynamicRules) {
            if (matchesDynamicRule(claim, item, amount, rule)) {
                BigDecimal ruleApproved = (rule.getOutcome() == AuditOutcome.WITHIN_POLICY) ? amount : BigDecimal.ZERO;
                setOutcome(item, rule.getOutcome(), "Custom Rule [" + rule.getRuleName() + "]: " + rule.getReasonMessage(), ruleApproved);
                return;
            }
        }

        setOutcome(item, AuditOutcome.WITHIN_POLICY,
                "Complies with Meridian Services policy (" + claim.getCityTier().getLabel() + ").",
                amount);
    }

    private boolean evaluateCategoryRule(
            ExpenseClaim claim,
            ExpenseLineItem item,
            BigDecimal amount,
            PolicySettings settings,
            Map<String, Set<LocalDate>> hotelBreakfastDatesByEmp,
            Map<String, BigDecimal> dailyMealTotals,
            Map<String, BigDecimal> dailyLocalTravelTotals,
            Map<String, BigDecimal> dailyLaundryTotals
    ) {
        String empDateKey = empKey(claim) + "|" + item.getExpenseDate();

        switch (item.getCategory()) {
            case HOTEL -> {
                if (settings.isRequireCompanyGstinOnHotel() && !Boolean.TRUE.equals(item.getCompanyGstinPresent())) {
                    setOutcome(item, AuditOutcome.NEEDS_INFO,
                            "P3: Hotel invoice is missing the company GSTIN.",
                            BigDecimal.ZERO);
                    return false;
                }
                if (settings.isRequireEmployeeNameOnHotel() && !Boolean.TRUE.equals(item.getEmployeeNameOnInvoice())) {
                    setOutcome(item, AuditOutcome.NEEDS_INFO,
                            "P3: Hotel invoice is missing the employee's name.",
                            BigDecimal.ZERO);
                    return false;
                }
                BigDecimal capPerNight = switch (claim.getCityTier()) {
                    case TIER_1 -> settings.getHotelCapTier1();
                    case TIER_2 -> settings.getHotelCapTier2();
                    case TIER_3 -> settings.getHotelCapTier3();
                };
                int nights = claim.getNightsCount() != null && claim.getNightsCount() > 0 ? claim.getNightsCount() : 1;
                BigDecimal baseAmount = item.getAmountExclGst() != null ? item.getAmountExclGst() : amount;
                BigDecimal perNight = baseAmount.divide(BigDecimal.valueOf(nights), 2, RoundingMode.HALF_UP);
                if (perNight.compareTo(capPerNight) > 0) {
                    BigDecimal allowedExcl = capPerNight.multiply(BigDecimal.valueOf(nights));
                    BigDecimal ratio = allowedExcl.divide(baseAmount, 4, RoundingMode.HALF_UP);
                    BigDecimal allowedIncl = amount.multiply(ratio).setScale(2, RoundingMode.HALF_UP);
                    setOutcome(item, AuditOutcome.OVER_LIMIT,
                            "P3: Hotel ₹" + perNight + "/night (excl. GST) exceeds " + claim.getCityTier().getLabel() + " limit of ₹" + capPerNight + "/night.",
                            allowedIncl);
                    return false;
                }
            }
            case MEALS -> {
                Set<LocalDate> breakfastDates = hotelBreakfastDatesByEmp.getOrDefault(empKey(claim), Collections.emptySet());
                boolean looksLikeBreakfast = Boolean.TRUE.equals(item.getIsBreakfastMeal())
                        || (item.getDescription() != null && item.getDescription().toLowerCase().contains("breakfast"));
                if (looksLikeBreakfast && breakfastDates.contains(item.getExpenseDate())) {
                    setOutcome(item, AuditOutcome.NOT_REIMBURSABLE,
                            "P4: Hotel stay on " + item.getExpenseDate() + " already includes breakfast; separate breakfast is not reimbursable.",
                            BigDecimal.ZERO);
                    return false;
                }
                BigDecimal dailyCap = switch (claim.getCityTier()) {
                    case TIER_1 -> settings.getMealDailyCapTier1();
                    case TIER_2 -> settings.getMealDailyCapTier2();
                    case TIER_3 -> settings.getMealDailyCapTier3();
                };
                BigDecimal prev = dailyMealTotals.getOrDefault(empDateKey, BigDecimal.ZERO);
                BigDecimal updated = prev.add(amount);
                dailyMealTotals.put(empDateKey, updated);
                if (updated.compareTo(dailyCap) > 0) {
                    BigDecimal remaining = dailyCap.subtract(prev).max(BigDecimal.ZERO);
                    setOutcome(item, AuditOutcome.OVER_LIMIT,
                            "P4: Combined meals on " + item.getExpenseDate() + " total ₹" + updated + ", exceeding " + claim.getCityTier().getLabel() + " daily cap of ₹" + dailyCap + ".",
                            remaining);
                    return false;
                }
            }
            case CLIENT_MEALS -> {
                if (isBlank(item.getAttendeeNames()) || isBlank(claim.getBusinessPurpose())) {
                    setOutcome(item, AuditOutcome.NEEDS_INFO,
                            "P5: Client meals require attendee names and business purpose.",
                            BigDecimal.ZERO);
                    return false;
                }
                if (item.getAttendeeCount() == null || item.getAttendeeCount() <= 0) {
                    setOutcome(item, AuditOutcome.NEEDS_INFO,
                            "P5: Attendee count is required to check the ₹" + settings.getClientMealPerHeadCap() + "/head cap.",
                            BigDecimal.ZERO);
                    return false;
                }
                BigDecimal perHead = amount.divide(BigDecimal.valueOf(item.getAttendeeCount()), 2, RoundingMode.HALF_UP);
                if (perHead.compareTo(settings.getClientMealPerHeadCap()) > 0) {
                    BigDecimal capped = settings.getClientMealPerHeadCap().multiply(BigDecimal.valueOf(item.getAttendeeCount()));
                    setOutcome(item, AuditOutcome.NEEDS_INFO,
                            "P5: Client meal is ₹" + perHead + "/head (above ₹" + settings.getClientMealPerHeadCap() + "/head); needs written manager approval.",
                            capped.min(amount));
                    return false;
                }
            }
            case LOCAL_TRAVEL -> {
                BigDecimal prev = dailyLocalTravelTotals.getOrDefault(empDateKey, BigDecimal.ZERO);
                BigDecimal updated = prev.add(amount);
                dailyLocalTravelTotals.put(empDateKey, updated);
                if (updated.compareTo(settings.getLocalTravelDailyCap()) > 0) {
                    BigDecimal remaining = settings.getLocalTravelDailyCap().subtract(prev).max(BigDecimal.ZERO);
                    setOutcome(item, AuditOutcome.OVER_LIMIT,
                            "P6: Local travel on " + item.getExpenseDate() + " totals ₹" + updated + ", exceeding ₹" + settings.getLocalTravelDailyCap() + "/day cap.",
                            remaining);
                    return false;
                }
            }
            case INTERCITY_TRAVEL -> {
                String mode = item.getTravelMode() != null ? item.getTravelMode().trim().toUpperCase() : "";
                String cls = item.getTravelClass() != null ? item.getTravelClass().trim().toUpperCase() : "";
                if ("AIR".equals(mode)) {
                    if (!cls.isEmpty() && !"ECONOMY".equals(cls)) {
                        setOutcome(item, AuditOutcome.NOT_REIMBURSABLE,
                                "P7: Air travel must be Economy class (found: " + item.getTravelClass() + ").",
                                BigDecimal.ZERO);
                        return false;
                    }
                    if (amount.compareTo(settings.getFlightPriorApprovalThreshold()) > 0 && isBlank(item.getPriorApprovalRef())) {
                        setOutcome(item, AuditOutcome.NEEDS_INFO,
                                "P7: Flight ticket ₹" + amount + " exceeds ₹" + settings.getFlightPriorApprovalThreshold() + " and needs a prior approval reference.",
                                BigDecimal.ZERO);
                        return false;
                    }
                } else if ("TRAIN".equals(mode)) {
                    if ("1AC".equals(cls) || "FIRST".equals(cls) || "EXECUTIVE".equals(cls)) {
                        setOutcome(item, AuditOutcome.NOT_REIMBURSABLE,
                                "P7: Train travel is capped at 2nd AC (found: " + item.getTravelClass() + ").",
                                BigDecimal.ZERO);
                        return false;
                    }
                }
            }
            case LAUNDRY -> {
                int nights = claim.getNightsCount() != null ? claim.getNightsCount() : 0;
                if (nights <= settings.getLaundryMinNightsExclusive()) {
                    setOutcome(item, AuditOutcome.NOT_REIMBURSABLE,
                            "P8: Laundry is only allowed for trips longer than " + settings.getLaundryMinNightsExclusive() + " nights (trip length: " + nights + ").",
                            BigDecimal.ZERO);
                    return false;
                }
                BigDecimal prev = dailyLaundryTotals.getOrDefault(empDateKey, BigDecimal.ZERO);
                BigDecimal updated = prev.add(amount);
                dailyLaundryTotals.put(empDateKey, updated);
                if (updated.compareTo(settings.getLaundryDailyCap()) > 0) {
                    BigDecimal remaining = settings.getLaundryDailyCap().subtract(prev).max(BigDecimal.ZERO);
                    setOutcome(item, AuditOutcome.OVER_LIMIT,
                            "P8: Laundry on " + item.getExpenseDate() + " totals ₹" + updated + ", exceeding ₹" + settings.getLaundryDailyCap() + "/day cap.",
                            remaining);
                    return false;
                }
            }
            default -> {
                // OTHER falls through to dynamic rules / WITHIN_POLICY
            }
        }
        return true;
    }

    private ExpenseLineItem checkDuplicates(
            ExpenseClaim claim,
            ExpenseLineItem item,
            Map<String, ExpenseLineItem> seenFileHashes,
            Map<String, ExpenseLineItem> seenBillNumbers,
            Map<String, ExpenseLineItem> seenVendorDateAmount
    ) {
        // Check exact image/PDF SHA-256 hash across different receipts (allow multiple split lines from the SAME ReceiptFile)
        if (item.getReceiptFile() != null && !isBlank(item.getReceiptFile().getSha256Hash())) {
            String hash = item.getReceiptFile().getSha256Hash();
            ExpenseLineItem existing = seenFileHashes.get(hash);
            if (existing != null && !Objects.equals(existing.getReceiptFile().getId(), item.getReceiptFile().getId())) {
                return existing;
            }
            seenFileHashes.putIfAbsent(hash, item);
        }

        // Check normalized bill number (excluding split lines belonging to the same ReceiptFile)
        if (!isBlank(item.getBillNumber()) && !item.getBillNumber().contains("?")) {
            String billKey = normalize(item.getVendorName()) + "|" + normalize(item.getBillNumber());
            ExpenseLineItem existing = seenBillNumbers.get(billKey);
            if (existing != null && !sameReceiptFile(existing, item)) {
                return existing;
            }
            seenBillNumbers.putIfAbsent(billKey, item);
        }

        // Check vendor + date + amount tuple across lines
        BigDecimal amt = effectiveAmount(item);
        if (!isBlank(item.getVendorName()) && item.getExpenseDate() != null && amt != null) {
            String tupleKey = normalize(item.getVendorName()) + "|" + item.getExpenseDate() + "|" + amt.setScale(2, RoundingMode.HALF_UP);
            ExpenseLineItem existing = seenVendorDateAmount.get(tupleKey);
            if (existing != null && !sameReceiptFile(existing, item)) {
                return existing;
            }
            seenVendorDateAmount.putIfAbsent(tupleKey, item);
        }

        return null;
    }

    private boolean sameReceiptFile(ExpenseLineItem a, ExpenseLineItem b) {
        return a.getReceiptFile() != null && b.getReceiptFile() != null
                && Objects.equals(a.getReceiptFile().getId(), b.getReceiptFile().getId());
    }

    private boolean matchesDynamicRule(ExpenseClaim claim, ExpenseLineItem item, BigDecimal amount, DynamicRule rule) {
        if (!"ALL".equalsIgnoreCase(rule.getTargetCategory())
                && !item.getCategory().name().equalsIgnoreCase(rule.getTargetCategory())) {
            return false;
        }

        String field = rule.getTargetField();
        String op = rule.getOperator() != null ? rule.getOperator().toUpperCase() : "GT";
        String threshold = rule.getThresholdValue() != null ? rule.getThresholdValue().trim() : "";

        if ("amountInclGst".equalsIgnoreCase(field) || "amountExclGst".equalsIgnoreCase(field)) {
            BigDecimal val = "amountExclGst".equalsIgnoreCase(field)
                    ? (item.getAmountExclGst() != null ? item.getAmountExclGst() : amount)
                    : amount;
            if (val == null) return false;
            try {
                BigDecimal target = new BigDecimal(threshold);
                return switch (op) {
                    case "GT" -> val.compareTo(target) > 0;
                    case "LT" -> val.compareTo(target) < 0;
                    case "EQ" -> val.compareTo(target) == 0;
                    default -> false;
                };
            } catch (NumberFormatException e) {
                return false;
            }
        }

        if ("nightsCount".equalsIgnoreCase(field)) {
            int nights = claim.getNightsCount() != null ? claim.getNightsCount() : 0;
            try {
                int target = Integer.parseInt(threshold);
                return switch (op) {
                    case "GT" -> nights > target;
                    case "LT" -> nights < target;
                    case "EQ" -> nights == target;
                    default -> false;
                };
            } catch (NumberFormatException e) {
                return false;
            }
        }

        String textVal = switch (field) {
            case "vendorName" -> item.getVendorName();
            case "description" -> item.getDescription();
            case "travelClass" -> item.getTravelClass();
            case "cityTier" -> claim.getCityTier().name();
            case "priorApprovalRef" -> item.getPriorApprovalRef();
            default -> "";
        };

        String safeVal = textVal != null ? textVal.trim() : "";
        return switch (op) {
            case "IS_EMPTY" -> safeVal.isEmpty();
            case "EQ" -> safeVal.equalsIgnoreCase(threshold);
            case "CONTAINS" -> !threshold.isEmpty() && safeVal.toLowerCase().contains(threshold.toLowerCase());
            case "NOT_CONTAINS" -> !threshold.isEmpty() && !safeVal.toLowerCase().contains(threshold.toLowerCase());
            default -> false;
        };
    }

    private String findNonReimbursableKeyword(ExpenseLineItem item, PolicySettings settings) {
        if (isBlank(settings.getNonReimbursableKeywords())) {
            return null;
        }
        String combined = ((item.getDescription() != null ? item.getDescription() : "") + " "
                + (item.getVendorName() != null ? item.getVendorName() : "")).toLowerCase();
        for (String kw : settings.getNonReimbursableKeywords().split(",")) {
            String trimmed = kw.trim().toLowerCase();
            if (!trimmed.isEmpty()) {
                Pattern wordPattern = Pattern.compile("\\b" + Pattern.quote(trimmed) + "\\b");
                if (wordPattern.matcher(combined).find()) {
                    return trimmed;
                }
            }
        }
        return null;
    }

    private void setOutcome(ExpenseLineItem item, AuditOutcome outcome, String reason, BigDecimal approvedAmount) {
        item.setAuditOutcome(outcome);
        item.setAuditReason(reason);
        item.setApprovedAmount(approvedAmount != null ? approvedAmount.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO);
    }

    private BigDecimal effectiveAmount(ExpenseLineItem item) {
        if (item.getAmountInclGst() != null) return item.getAmountInclGst();
        if (item.getAmountInFigures() != null) return item.getAmountInFigures();
        return item.getAmountExclGst();
    }

    private String empKey(ExpenseClaim claim) {
        return claim.getEmployeeId() != null ? claim.getEmployeeId().trim().toLowerCase() : "unknown";
    }

    private String empMonthKey(ExpenseClaim claim) {
        return empKey(claim) + "|" + (claim.getClaimMonth() != null ? claim.getClaimMonth() : "");
    }

    private String normalize(String s) {
        return s == null ? "" : s.trim().toLowerCase().replaceAll("\\s+", " ");
    }

    private boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
