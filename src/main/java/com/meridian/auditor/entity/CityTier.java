package com.meridian.auditor.entity;

public enum CityTier {
    TIER_1("Tier 1"),
    TIER_2("Tier 2"),
    TIER_3("Tier 3");

    private final String label;

    CityTier(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
