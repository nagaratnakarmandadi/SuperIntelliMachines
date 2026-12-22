package com.meridian.auditor.entity;

public enum ClaimStatus {
    PENDING_REVIEW("Pending Review"),
    NEEDS_INFO("Needs Info"),
    APPROVED("Approved"),
    REJECTED("Rejected");

    private final String label;

    ClaimStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
