package com.meridian.auditor.service.export;

import com.meridian.auditor.dto.EmployeeMonthlySummary;
import com.meridian.auditor.entity.ExpenseClaim;
import com.meridian.auditor.entity.ExpenseLineItem;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.List;

@Service
public class CsvReportService {

    public byte[] generateCsv(List<EmployeeMonthlySummary> summaries, List<ExpenseClaim> claims) {
        StringBuilder sb = new StringBuilder();
        sb.append("EMPLOYEE SUMMARY\n");
        sb.append("Employee ID,Employee Name,Month,Claims,Line Items,Flagged Items,Total Claimed (INR),Policy Eligible (INR),Finance Approved (INR),Approval Required\n");
        for (EmployeeMonthlySummary s : summaries) {
            sb.append(csv(s.getEmployeeId())).append(',')
              .append(csv(s.getEmployeeName())).append(',')
              .append(csv(s.getClaimMonth())).append(',')
              .append(s.getClaimCount()).append(',')
              .append(s.getLineCount()).append(',')
              .append(s.getFlaggedCount()).append(',')
              .append(s.getTotalClaimed()).append(',')
              .append(s.getTotalEligible()).append(',')
              .append(s.getTotalApproved()).append(',')
              .append(csv(s.getApprovalSummary())).append('\n');
        }

        sb.append("\nITEMIZED AUDIT LEDGER\n");
        sb.append("Claim ID,Employee,City,Tier,Purpose,Claim Status,Line ID,Vendor,Bill No,Expense Date,Category,Claimed (INR),Approved (INR),Outcome,Reason,Reviewer Note\n");
        for (ExpenseClaim c : claims) {
            for (ExpenseLineItem l : c.getLineItems()) {
                sb.append(c.getId()).append(',')
                  .append(csv(c.getEmployeeName())).append(',')
                  .append(csv(c.getCity())).append(',')
                  .append(csv(c.getCityTier().getLabel())).append(',')
                  .append(csv(c.getBusinessPurpose())).append(',')
                  .append(csv(c.getStatus().getLabel())).append(',')
                  .append(l.getId()).append(',')
                  .append(csv(l.getVendorName())).append(',')
                  .append(csv(l.getBillNumber())).append(',')
                  .append(l.getExpenseDate() != null ? l.getExpenseDate() : "").append(',')
                  .append(csv(l.getCategory().getLabel())).append(',')
                  .append(l.getAmountInclGst() != null ? l.getAmountInclGst() : "0.00").append(',')
                  .append(l.getApprovedAmount() != null ? l.getApprovedAmount() : "0.00").append(',')
                  .append(csv(l.getAuditOutcome().getLabel())).append(',')
                  .append(csv(l.getAuditReason())).append(',')
                  .append(csv(c.getReviewerNote())).append('\n');
            }
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private String csv(String value) {
        if (value == null) return "\"\"";
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }
}
