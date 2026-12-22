package com.meridian.auditor.controller;

import com.meridian.auditor.dto.EmployeeMonthlySummary;
import com.meridian.auditor.entity.ExpenseClaim;
import com.meridian.auditor.service.ClaimService;
import com.meridian.auditor.service.export.CsvReportService;
import com.meridian.auditor.service.export.PdfReportService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.math.BigDecimal;
import java.util.List;

@Controller
@RequestMapping("/reports")
public class ReportController {

    private final ClaimService claimService;
    private final CsvReportService csvReportService;
    private final PdfReportService pdfReportService;

    public ReportController(
            ClaimService claimService,
            CsvReportService csvReportService,
            PdfReportService pdfReportService) {
        this.claimService = claimService;
        this.csvReportService = csvReportService;
        this.pdfReportService = pdfReportService;
    }

    @GetMapping
    public String reportsPage(@RequestParam(required = false) String month, Model model) {
        List<EmployeeMonthlySummary> summaries = claimService.getMonthlySummaries(month);
        BigDecimal grandClaimed = summaries.stream()
                .map(EmployeeMonthlySummary::getTotalClaimed)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal grandEligible = summaries.stream()
                .map(EmployeeMonthlySummary::getTotalEligible)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal grandApproved = summaries.stream()
                .map(EmployeeMonthlySummary::getTotalApproved)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        model.addAttribute("summaries", summaries);
        model.addAttribute("months", claimService.getAvailableMonths());
        model.addAttribute("selectedMonth", month != null ? month : "");
        model.addAttribute("grandClaimed", grandClaimed);
        model.addAttribute("grandEligible", grandEligible);
        model.addAttribute("grandApproved", grandApproved);
        return "reports";
    }

    @GetMapping("/export/csv")
    public ResponseEntity<byte[]> exportCsv(@RequestParam(required = false) String month) {
        List<EmployeeMonthlySummary> summaries = claimService.getMonthlySummaries(month);
        List<ExpenseClaim> claims = claimService.getClaims(month, null);
        byte[] csv = csvReportService.generateCsv(summaries, claims);
        String suffix = (month != null && !month.isBlank()) ? month : "all-months";

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"meridian-expense-report-" + suffix + ".csv\"")
                .body(csv);
    }

    @GetMapping("/export/pdf")
    public ResponseEntity<byte[]> exportPdf(@RequestParam(required = false) String month) {
        List<EmployeeMonthlySummary> summaries = claimService.getMonthlySummaries(month);
        List<ExpenseClaim> claims = claimService.getClaims(month, null);
        String label = (month != null && !month.isBlank()) ? month : "All Months";
        byte[] pdf = pdfReportService.generatePdf(label, summaries, claims);
        String suffix = (month != null && !month.isBlank()) ? month : "all-months";

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"meridian-expense-report-" + suffix + ".pdf\"")
                .body(pdf);
    }
}
