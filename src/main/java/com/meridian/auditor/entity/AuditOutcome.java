package com.meridian.auditor.entity;

public enum AuditOutcome {
    WITHIN_POLICY("Within policy"),
    OVER_LIMIT("Over limit"),
    NEEDS_INFO("Needs info"),
    POSSIBLE_DUPLICATE("Possible duplicate"),
    NOT_REIMBURSABLE("Not reimbursable");

    private final String label;

    AuditOutcome(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
