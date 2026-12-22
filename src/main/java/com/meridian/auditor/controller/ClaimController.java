package com.meridian.auditor.controller;

import com.meridian.auditor.entity.ClaimStatus;
import com.meridian.auditor.entity.ExpenseCategory;
import com.meridian.auditor.entity.ExpenseClaim;
import com.meridian.auditor.service.ClaimService;
import com.meridian.auditor.service.SampleDataService;
import com.meridian.auditor.service.policy.PolicyAuditEngine;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

@Controller
public class ClaimController {

    private final ClaimService claimService;
    private final PolicyAuditEngine auditEngine;
    private final SampleDataService sampleDataService;

    public ClaimController(
            ClaimService claimService,
            PolicyAuditEngine auditEngine,
            SampleDataService sampleDataService) {
        this.claimService = claimService;
        this.auditEngine = auditEngine;
        this.sampleDataService = sampleDataService;
    }

    @GetMapping("/")
    public String root() {
        return "redirect:/claims";
    }

    @GetMapping("/claims")
    public String reviewQueue(
            @RequestParam(required = false) String month,
            @RequestParam(required = false) ClaimStatus status,
            Model model) {
        List<ExpenseClaim> claims = claimService.getClaims(month, status);
        BigDecimal totalClaimed = claims.stream()
                .map(c -> c.getTotalClaimed() != null ? c.getTotalClaimed() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalApproved = claims.stream()
                .map(c -> c.getTotalApproved() != null ? c.getTotalApproved() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        model.addAttribute("claims", claims);
        model.addAttribute("months", claimService.getAvailableMonths());
        model.addAttribute("selectedMonth", month != null ? month : "");
        model.addAttribute("selectedStatus", status);
        model.addAttribute("statuses", ClaimStatus.values());
        model.addAttribute("totalClaimed", totalClaimed);
        model.addAttribute("totalApproved", totalApproved);
        model.addAttribute("sampleFiles", sampleDataService.listSampleFilenames());
        return "claims";
    }

    @GetMapping("/claims/new")
    public String newClaimForm(Model model) {
        model.addAttribute("today", LocalDate.now());
        model.addAttribute("categories", ExpenseCategory.values());
        model.addAttribute("sampleFiles", sampleDataService.listSampleFilenames());
        return "claim-new";
    }

    @PostMapping("/claims/api/extract-preview")
    @ResponseBody
    public ClaimService.ReceiptPreviewResponse previewExtraction(
            @RequestParam(value = "files", required = false) List<MultipartFile> files,
            @RequestParam(required = false) String employeeNote) throws Exception {
        return claimService.previewUploads(files, employeeNote);
    }

    @PostMapping("/claims/upload")
    public String uploadClaim(
            @RequestParam String employeeId,
            @RequestParam(required = false) String employeeName,
            @RequestParam(required = false) String businessPurpose,
            @RequestParam(required = false) String city,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate submissionDate,
            @RequestParam(required = false, defaultValue = "1") Integer nightsCount,
            @RequestParam(required = false) String employeeNote,
            @RequestParam(value = "files", required = false) List<MultipartFile> files,
            @RequestParam(value = "addNoReceiptItem", required = false, defaultValue = "false") boolean addNoReceiptItem,
            @RequestParam(required = false) String noReceiptDesc,
            @RequestParam(required = false) BigDecimal noReceiptAmount,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate noReceiptDate,
            @RequestParam(required = false) String noReceiptCategory,
            @RequestParam(required = false) String prefetchedExtractionsJson,
            RedirectAttributes redirectAttributes) {
        try {
            ExpenseClaim saved = claimService.createClaimFromUploads(
                    employeeId, employeeName, businessPurpose, city,
                    submissionDate, nightsCount, employeeNote, files,
                    addNoReceiptItem, noReceiptDesc, noReceiptAmount, noReceiptDate, noReceiptCategory,
                    prefetchedExtractionsJson
            );
            redirectAttributes.addFlashAttribute("success", "Receipts extracted and audited against Meridian policy.");
            return "redirect:/claims/" + saved.getId();
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to process receipts: " + e.getMessage());
            return "redirect:/claims/new";
        }
    }

    @GetMapping("/claims/{id}")
    public String claimDetail(@PathVariable Long id, Model model, RedirectAttributes redirectAttributes) {
        ExpenseClaim claim = claimService.getClaim(id);
        if (claim == null) {
            redirectAttributes.addFlashAttribute("error", "Claim not found.");
            return "redirect:/claims";
        }
        model.addAttribute("claim", claim);
        model.addAttribute("categories", ExpenseCategory.values());
        return "claim-detail";
    }

    @PostMapping("/claims/{claimId}/lines/{lineId}/update")
    public String updateLineItem(
            @PathVariable Long claimId,
            @PathVariable Long lineId,
            @RequestParam(required = false) String vendorName,
            @RequestParam(required = false) String vendorCity,
            @RequestParam(required = false) String billNumber,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate expenseDate,
            @RequestParam(required = false) ExpenseCategory category,
            @RequestParam(required = false) String description,
            @RequestParam(required = false) BigDecimal amountExclGst,
            @RequestParam(required = false) BigDecimal gstAmount,
            @RequestParam(required = false) BigDecimal amountInclGst,
            @RequestParam(required = false, defaultValue = "false") Boolean includesBreakfast,
            @RequestParam(required = false, defaultValue = "false") Boolean isBreakfastMeal,
            @RequestParam(required = false, defaultValue = "false") Boolean companyGstinPresent,
            @RequestParam(required = false, defaultValue = "false") Boolean employeeNameOnInvoice,
            @RequestParam(required = false) String guestNameOnInvoice,
            @RequestParam(required = false) Integer attendeeCount,
            @RequestParam(required = false) String attendeeNames,
            @RequestParam(required = false) String travelMode,
            @RequestParam(required = false) String travelClass,
            @RequestParam(required = false) String priorApprovalRef,
            @RequestParam(required = false) String businessPurpose,
            RedirectAttributes redirectAttributes) {
        claimService.updateLineItem(
                claimId, lineId, vendorName, vendorCity, billNumber, expenseDate, category, description,
                amountExclGst, gstAmount, amountInclGst, includesBreakfast, isBreakfastMeal,
                companyGstinPresent, employeeNameOnInvoice, guestNameOnInvoice, attendeeCount, attendeeNames,
                travelMode, travelClass, priorApprovalRef, businessPurpose
        );
        redirectAttributes.addFlashAttribute("success", "Line item updated and policy audit re-run across all month claims.");
        return "redirect:/claims/" + claimId;
    }

    @PostMapping("/claims/{id}/decide")
    public String decideClaim(
            @PathVariable Long id,
            @RequestParam ClaimStatus decision,
            @RequestParam(required = false) String reviewerNote,
            @RequestParam(required = false, defaultValue = "false") boolean financeHeadSignoff,
            RedirectAttributes redirectAttributes) {
        String error = claimService.decideClaim(id, decision, reviewerNote, financeHeadSignoff);
        if (error != null) {
            redirectAttributes.addFlashAttribute("error", error);
        } else {
            redirectAttributes.addFlashAttribute("success", "Claim #" + id + " marked as " + decision.getLabel() + ".");
        }
        return "redirect:/claims";
    }

    @PostMapping("/claims/{id}/delete")
    public String deleteClaim(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        claimService.deleteClaim(id);
        redirectAttributes.addFlashAttribute("success", "Claim #" + id + " removed and remaining claims re-audited.");
        return "redirect:/claims";
    }

    @PostMapping("/claims/reaudit-all")
    public String reauditAll(RedirectAttributes redirectAttributes) {
        auditEngine.auditAllClaims();
        redirectAttributes.addFlashAttribute("success", "Re-audited all claims using the latest policy settings.");
        return "redirect:/claims";
    }

    @PostMapping("/claims/load-demo")
    public String loadDemoPack(RedirectAttributes redirectAttributes) {
        try {
            sampleDataService.loadDemoClaims();
            redirectAttributes.addFlashAttribute("success", "Loaded 12-receipt Meridian demo starter pack across 3 claims.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Could not load demo pack: " + e.getMessage());
        }
        return "redirect:/claims";
    }

    @GetMapping("/uploads/{filename:.+}")
    @ResponseBody
    public ResponseEntity<Resource> serveUpload(@PathVariable String filename) throws Exception {
        Path path = claimService.resolveReceiptPath(filename);
        if (path == null) {
            return ResponseEntity.notFound().build();
        }
        return servePath(path);
    }

    @GetMapping("/samples/{filename:.+}")
    @ResponseBody
    public ResponseEntity<Resource> serveSample(@PathVariable String filename) throws Exception {
        Path path = sampleDataService.resolveSampleFile(filename);
        if (path == null) {
            return ResponseEntity.notFound().build();
        }
        return servePath(path);
    }

    private ResponseEntity<Resource> servePath(Path path) throws Exception {
        String probe = Files.probeContentType(path);
        MediaType mediaType = probe != null ? MediaType.parseMediaType(probe) : MediaType.APPLICATION_OCTET_STREAM;
        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + path.getFileName() + "\"")
                .body(new UrlResource(path.toUri()));
    }
}
