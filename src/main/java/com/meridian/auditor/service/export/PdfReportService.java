package com.meridian.auditor.service.export;

import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.meridian.auditor.dto.EmployeeMonthlySummary;
import com.meridian.auditor.entity.ExpenseClaim;
import com.meridian.auditor.entity.ExpenseLineItem;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.List;

@Service
public class PdfReportService {

    public byte[] generatePdf(String monthLabel, List<EmployeeMonthlySummary> summaries, List<ExpenseClaim> claims) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4.rotate(), 28, 28, 28, 28);
        PdfWriter.getInstance(doc, out);
        doc.open();

        Font titleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16, new Color(15, 23, 42));
        Font sectionFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 12, new Color(30, 64, 175));
        Font headFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9, Color.WHITE);
        Font cellFont = FontFactory.getFont(FontFactory.HELVETICA, 8, Color.BLACK);

        doc.add(new Paragraph("Meridian Services — Month-End Expense Audit Report (" + monthLabel + ")", titleFont));
        doc.add(new Paragraph(" "));

        doc.add(new Paragraph("1. Employee Summary (Claimed vs. Approved)", sectionFont));
        doc.add(new Paragraph(" "));

        PdfPTable summaryTable = new PdfPTable(new float[]{1.1f, 1.8f, 1.0f, 0.8f, 0.8f, 1.3f, 1.3f, 1.3f, 1.9f});
        summaryTable.setWidthPercentage(100);
        addHeaders(summaryTable, headFont, "Emp ID", "Employee", "Month", "Claims", "Flagged", "Claimed (INR)", "Eligible (INR)", "Approved (INR)", "Approval Gate");
        for (EmployeeMonthlySummary s : summaries) {
            addCell(summaryTable, cellFont, s.getEmployeeId());
            addCell(summaryTable, cellFont, s.getEmployeeName());
            addCell(summaryTable, cellFont, s.getClaimMonth());
            addCell(summaryTable, cellFont, String.valueOf(s.getClaimCount()));
            addCell(summaryTable, cellFont, String.valueOf(s.getFlaggedCount()));
            addCell(summaryTable, cellFont, String.valueOf(s.getTotalClaimed()));
            addCell(summaryTable, cellFont, String.valueOf(s.getTotalEligible()));
            addCell(summaryTable, cellFont, String.valueOf(s.getTotalApproved()));
            addCell(summaryTable, cellFont, s.getApprovalSummary());
        }
        doc.add(summaryTable);
        doc.add(new Paragraph(" "));

        doc.add(new Paragraph("2. Itemized Audit Findings", sectionFont));
        doc.add(new Paragraph(" "));

        PdfPTable itemTable = new PdfPTable(new float[]{0.8f, 1.5f, 1.6f, 1.1f, 1.2f, 1.1f, 1.1f, 1.5f, 3.2f});
        itemTable.setWidthPercentage(100);
        addHeaders(itemTable, headFont, "Claim", "Employee", "Vendor", "Date", "Category", "Claimed", "Approved", "Outcome", "Policy Reason");
        for (ExpenseClaim c : claims) {
            for (ExpenseLineItem l : c.getLineItems()) {
                addCell(itemTable, cellFont, "#" + c.getId() + " (" + c.getStatus().getLabel() + ")");
                addCell(itemTable, cellFont, c.getEmployeeName());
                addCell(itemTable, cellFont, l.getVendorName() != null ? l.getVendorName() : "-");
                addCell(itemTable, cellFont, l.getExpenseDate() != null ? l.getExpenseDate().toString() : "Missing");
                addCell(itemTable, cellFont, l.getCategory().getLabel());
                addCell(itemTable, cellFont, l.getAmountInclGst() != null ? l.getAmountInclGst().toString() : "-");
                addCell(itemTable, cellFont, l.getApprovedAmount() != null ? l.getApprovedAmount().toString() : "0.00");
                addCell(itemTable, cellFont, l.getAuditOutcome().getLabel());
                addCell(itemTable, cellFont, l.getAuditReason() != null ? l.getAuditReason() : "");
            }
        }
        doc.add(itemTable);
        doc.close();
        return out.toByteArray();
    }

    private void addHeaders(PdfPTable table, Font font, String... headers) {
        for (String h : headers) {
            PdfPCell cell = new PdfPCell(new Phrase(h, font));
            cell.setBackgroundColor(new Color(15, 23, 42));
            cell.setPadding(5);
            table.addCell(cell);
        }
    }

    private void addCell(PdfPTable table, Font font, String text) {
        PdfPCell cell = new PdfPCell(new Phrase(text != null ? text : "", font));
        cell.setPadding(4);
        table.addCell(cell);
    }
}
