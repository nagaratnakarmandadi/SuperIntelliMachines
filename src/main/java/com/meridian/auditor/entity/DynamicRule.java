package com.meridian.auditor.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "dynamic_rules")
@Getter
@Setter
@NoArgsConstructor
public class DynamicRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String ruleName;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(nullable = false)
    private String targetCategory = "ALL"; // ALL or ExpenseCategory name

    @Column(nullable = false)
    private String targetField = "amountInclGst"; // amountInclGst, amountExclGst, vendorName, description, travelClass, cityTier, nightsCount, priorApprovalRef

    @Column(nullable = false)
    private String operator = "GT"; // GT, LT, EQ, CONTAINS, NOT_CONTAINS, IS_EMPTY

    private String thresholdValue;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AuditOutcome outcome = AuditOutcome.OVER_LIMIT;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String reasonMessage;
}
