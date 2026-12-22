package com.meridian.auditor.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Data
public class ExtractedReceiptData {
    private String detectedLanguage = "English";
    private String translatedNote;
    private boolean offlineMode = false;
    private String warningMessage;
    private List<ExtractedLineItem> items = new ArrayList<>();

    @Data
    public static class ExtractedLineItem {
        private String vendorName;
        private String vendorCity;
        private String billNumber;
        private String expenseDate; // YYYY-MM-DD or null
        private String category = "OTHER";
        private String description;
        private BigDecimal amountExclGst;
        private BigDecimal gstAmount;
        private BigDecimal amountInclGst;
        private BigDecimal amountInFigures;
        private BigDecimal amountInWords;
        private String amountInWordsText;
        private Boolean includesBreakfast = false;
        private Boolean isBreakfastMeal = false;
        private Boolean companyGstinPresent = false;
        private Boolean employeeNameOnInvoice = false;
        private String guestNameOnInvoice;
        private Integer nightsCount;
        private Integer attendeeCount;
        private String attendeeNames;
        private String travelMode;
        private String travelClass;
        private String priorApprovalRef;
        private Double confidence = 0.9;
        private List<String> unreadableFields = new ArrayList<>();
    }
}
