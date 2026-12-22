package com.meridian.auditor.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "expense_claims")
@Getter
@Setter
@NoArgsConstructor
public class ExpenseClaim {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String employeeId;

    @Column(nullable = false)
    private String employeeName;

    @Column(nullable = false, length = 7)
    private String claimMonth; // YYYY-MM

    @Column(nullable = false)
    private LocalDate submissionDate;

    private String businessPurpose;

    @Column(nullable = false)
    private String city;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CityTier cityTier = CityTier.TIER_3;

    private LocalDate tripStartDate;
    private LocalDate tripEndDate;
    private Integer nightsCount = 1;

    @Column(columnDefinition = "TEXT")
    private String employeeNote;

    @Column(columnDefinition = "TEXT")
    private String translatedNote;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ClaimStatus status = ClaimStatus.PENDING_REVIEW;

    @Column(nullable = false)
    private boolean requiresManagerApproval = true;

    @Column(nullable = false)
    private boolean requiresFinanceHead = false;

    @Column(columnDefinition = "TEXT")
    private String reviewerNote;

    @Column(nullable = false)
    private boolean offlineFallback = false;

    @Column(nullable = false)
    private boolean demoData = false;

    @Column(columnDefinition = "TEXT")
    private String extractionWarning;

    @Column(precision = 12, scale = 2)
    private BigDecimal totalClaimed = BigDecimal.ZERO;

    @Column(precision = 12, scale = 2)
    private BigDecimal totalApproved = BigDecimal.ZERO;

    private LocalDateTime createdAt = LocalDateTime.now();

    @OneToMany(mappedBy = "claim", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<ReceiptFile> receipts = new ArrayList<>();

    @OneToMany(mappedBy = "claim", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<ExpenseLineItem> lineItems = new ArrayList<>();
}
