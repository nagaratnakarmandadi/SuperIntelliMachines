package com.meridian.auditor.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "expense_line_items")
@Getter
@Setter
@NoArgsConstructor
public class ExpenseLineItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "claim_id", nullable = false)
    private ExpenseClaim claim;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "receipt_file_id")
    private ReceiptFile receiptFile;

    private String vendorName;
    private String vendorCity;
    private String billNumber;
    private LocalDate expenseDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ExpenseCategory category = ExpenseCategory.OTHER;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(precision = 12, scale = 2)
    private BigDecimal amountExclGst;

    @Column(precision = 12, scale = 2)
    private BigDecimal gstAmount;

    @Column(precision = 12, scale = 2)
    private BigDecimal amountInclGst;

    @Column(precision = 12, scale = 2)
    private BigDecimal amountInFigures;

    @Column(precision = 12, scale = 2)
    private BigDecimal amountInWords;

    private String amountInWordsText;

    private Boolean includesBreakfast = false;
    private Boolean isBreakfastMeal = false;
    private Boolean companyGstinPresent = false;
    private Boolean employeeNameOnInvoice = false;
    private String guestNameOnInvoice;

    private Integer attendeeCount;
    private String attendeeNames;

    private String travelMode;   // AIR, TRAIN, CAB, AUTO, METRO, OTHER
    private String travelClass;  // ECONOMY, BUSINESS, FIRST, 2AC, 3AC, 1AC, SLEEPER
    private String priorApprovalRef;

    private Boolean hasReceipt = true;

    @Column(columnDefinition = "TEXT")
    private String unreadableFields; // comma-separated field names

    private Double aiConfidence;
    private Boolean userEdited = false;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AuditOutcome auditOutcome = AuditOutcome.NEEDS_INFO;

    @Column(columnDefinition = "TEXT")
    private String auditReason;

    private Long duplicateOfLineId;
    private Long duplicateOfClaimId;

    @Column(precision = 12, scale = 2)
    private BigDecimal approvedAmount = BigDecimal.ZERO;
}
