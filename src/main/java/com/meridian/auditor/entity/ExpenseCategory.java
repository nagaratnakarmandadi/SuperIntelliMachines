package com.meridian.auditor.entity;

public enum ExpenseCategory {
    HOTEL("Hotel"),
    MEALS("Meals"),
    CLIENT_MEALS("Client Meals"),
    LOCAL_TRAVEL("Local Travel"),
    INTERCITY_TRAVEL("Intercity Travel"),
    LAUNDRY("Laundry"),
    ALCOHOL_TOBACCO_PERSONAL("Non-Reimbursable / Personal"),
    OTHER("Other");

    private final String label;

    ExpenseCategory(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
