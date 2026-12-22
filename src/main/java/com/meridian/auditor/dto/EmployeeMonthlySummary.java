package com.meridian.auditor.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class EmployeeMonthlySummary {
    private String employeeId;
    private String employeeName;
    private String claimMonth;
    private int claimCount;
    private int lineCount;
    private int flaggedCount;
    private BigDecimal totalClaimed;
    private BigDecimal totalEligible;
    private BigDecimal totalApproved;
    private boolean requiresFinanceHead;
    private String approvalSummary;
}
