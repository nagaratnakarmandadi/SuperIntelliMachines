package com.meridian.auditor.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

@Entity
@Table(name = "policy_settings")
@Getter
@Setter
@NoArgsConstructor
public class PolicySettings {

    @Id
    private Long id = 1L;

    @Column(columnDefinition = "TEXT")
    private String tier1Cities = "Mumbai, Delhi NCR, Delhi, New Delhi, Gurugram, Noida, Bengaluru, Bangalore, Hyderabad, Chennai, Kolkata";

    @Column(columnDefinition = "TEXT")
    private String tier2Cities = "Pune, Ahmedabad, Jaipur, Visakhapatnam, Kochi, Lucknow, Chandigarh";

    // P1: Submission window
    private int submissionWindowDays = 30;

    // P2: Receipts
    @Column(precision = 12, scale = 2)
    private BigDecimal noReceiptItemLimit = new BigDecimal("200.00");

    @Column(precision = 12, scale = 2)
    private BigDecimal noReceiptMonthlyCap = new BigDecimal("1000.00");

    // P3: Hotel per night excl. GST
    @Column(precision = 12, scale = 2)
    private BigDecimal hotelCapTier1 = new BigDecimal("5500.00");

    @Column(precision = 12, scale = 2)
    private BigDecimal hotelCapTier2 = new BigDecimal("4000.00");

    @Column(precision = 12, scale = 2)
    private BigDecimal hotelCapTier3 = new BigDecimal("2500.00");

    private boolean requireCompanyGstinOnHotel = true;
    private boolean requireEmployeeNameOnHotel = true;

    // P4: Meals while travelling (per day combined)
    @Column(precision = 12, scale = 2)
    private BigDecimal mealDailyCapTier1 = new BigDecimal("1000.00");

    @Column(precision = 12, scale = 2)
    private BigDecimal mealDailyCapTier2 = new BigDecimal("800.00");

    @Column(precision = 12, scale = 2)
    private BigDecimal mealDailyCapTier3 = new BigDecimal("600.00");

    // P5: Client meals
    @Column(precision = 12, scale = 2)
    private BigDecimal clientMealPerHeadCap = new BigDecimal("1500.00");

    // P6: Local travel
    @Column(precision = 12, scale = 2)
    private BigDecimal localTravelDailyCap = new BigDecimal("1500.00");

    // P7: Intercity travel
    @Column(precision = 12, scale = 2)
    private BigDecimal flightPriorApprovalThreshold = new BigDecimal("10000.00");

    // P8: Laundry (trips longer than 3 nights)
    private int laundryMinNightsExclusive = 3;

    @Column(precision = 12, scale = 2)
    private BigDecimal laundryDailyCap = new BigDecimal("400.00");

    // P9: Non-reimbursable keywords
    @Column(columnDefinition = "TEXT")
    private String nonReimbursableKeywords = "alcohol,beer,wine,whisky,whiskey,vodka,rum,gin,liquor,bar,cocktail,tobacco,cigarette,cigar,minibar,in-room entertainment,pay-per-view,fine,penalty,challan,personal purchase,personal";

    // P12: Finance head approval threshold per employee per month
    @Column(precision = 12, scale = 2)
    private BigDecimal financeHeadMonthlyThreshold = new BigDecimal("25000.00");
}
