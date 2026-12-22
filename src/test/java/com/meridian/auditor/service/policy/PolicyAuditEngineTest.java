package com.meridian.auditor.service.policy;

import com.meridian.auditor.entity.*;
import com.meridian.auditor.repository.DynamicRuleRepository;
import com.meridian.auditor.repository.ExpenseClaimRepository;
import com.meridian.auditor.repository.PolicySettingsRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PolicyAuditEngineTest {

    private PolicyAuditEngine engine;
    private PolicySettings settings;

    @BeforeEach
    void setUp() {
        ExpenseClaimRepository claimRepo = Mockito.mock(ExpenseClaimRepository.class);
        PolicySettingsRepository settingsRepo = Mockito.mock(PolicySettingsRepository.class);
        DynamicRuleRepository ruleRepo = Mockito.mock(DynamicRuleRepository.class);
        PolicyService policyService = new PolicyService(settingsRepo, ruleRepo);
        engine = new PolicyAuditEngine(claimRepo, policyService);
        settings = new PolicySettings();
    }

    @Test
    void testHotelSplitAlcoholAndBreakfastOverlap() {
        ExpenseClaim claim = baseClaim(1L, "EMP-1", "Bengaluru", 2, LocalDate.of(2026, 12, 20));

        ExpenseLineItem room = line(10L, claim, "Hotel Grand", "B-1", LocalDate.of(2026, 12, 10),
                ExpenseCategory.HOTEL, "Room tariff", "10000", "11200");
        room.setIncludesBreakfast(true);
        room.setCompanyGstinPresent(true);
        room.setEmployeeNameOnInvoice(true);

        ExpenseLineItem bar = line(11L, claim, "Hotel Grand", "B-1", LocalDate.of(2026, 12, 10),
                ExpenseCategory.ALCOHOL_TOBACCO_PERSONAL, "2x Beer & minibar", "900", "1062");

        ExpenseLineItem bfast = line(12L, claim, "Cafe", "C-9", LocalDate.of(2026, 12, 11),
                ExpenseCategory.MEALS, "Morning breakfast", "300", "315");
        bfast.setIsBreakfastMeal(true);

        claim.getLineItems().addAll(List.of(room, bar, bfast));

        engine.auditClaimsInMemory(List.of(claim), settings, List.of());

        assertEquals(AuditOutcome.WITHIN_POLICY, room.getAuditOutcome());
        assertEquals(AuditOutcome.NOT_REIMBURSABLE, bar.getAuditOutcome());
        assertEquals(0, bar.getApprovedAmount().compareTo(BigDecimal.ZERO));
        assertEquals(AuditOutcome.NOT_REIMBURSABLE, bfast.getAuditOutcome());
    }

    @Test
    void testCombinedDailyMealsExceedTierCap() {
        ExpenseClaim c1 = baseClaim(1L, "EMP-1", "Bengaluru", 1, LocalDate.of(2026, 12, 20));
        ExpenseLineItem lunch = line(1L, c1, "Annapurna", "L-1", LocalDate.of(2026, 12, 12),
                ExpenseCategory.MEALS, "Lunch", "450", "472.50");
        c1.getLineItems().add(lunch);

        ExpenseClaim c2 = baseClaim(2L, "EMP-1", "Bengaluru", 1, LocalDate.of(2026, 12, 20));
        ExpenseLineItem dinner = line(2L, c2, "Bawarchi", "D-2", LocalDate.of(2026, 12, 12),
                ExpenseCategory.MEALS, "Dinner", "650", "682.50");
        c2.getLineItems().add(dinner);

        engine.auditClaimsInMemory(List.of(c1, c2), settings, List.of());

        assertEquals(AuditOutcome.WITHIN_POLICY, lunch.getAuditOutcome());
        assertEquals(AuditOutcome.OVER_LIMIT, dinner.getAuditOutcome());
        assertEquals(0, new BigDecimal("527.50").compareTo(dinner.getApprovedAmount()));
    }

    @Test
    void testWordsVsFiguresMismatchAndUnreadableFields() {
        ExpenseClaim claim = baseClaim(1L, "EMP-2", "Pune", 1, LocalDate.of(2026, 12, 20));
        ExpenseLineItem mismatch = line(1L, claim, "Royal Darbar", "R-1", LocalDate.of(2026, 12, 13),
                ExpenseCategory.MEALS, "Snacks", "800", "800");
        mismatch.setAmountInFigures(new BigDecimal("800"));
        mismatch.setAmountInWords(new BigDecimal("1800"));

        ExpenseLineItem blurry = line(2L, claim, "Metro Mart", "M-?", null,
                ExpenseCategory.MEALS, "Blurry", null, null);
        blurry.setUnreadableFields("expenseDate, amountInclGst");

        claim.getLineItems().addAll(List.of(mismatch, blurry));

        engine.auditClaimsInMemory(List.of(claim), settings, List.of());

        assertEquals(AuditOutcome.NEEDS_INFO, mismatch.getAuditOutcome());
        assertTrue(mismatch.getAuditReason().contains("does not match"));
        assertEquals(AuditOutcome.NEEDS_INFO, blurry.getAuditOutcome());
        assertEquals(ClaimStatus.NEEDS_INFO, claim.getStatus());
    }

    @Test
    void testDuplicateDetectionAcrossClaimsByHashAndTuple() {
        ExpenseClaim c1 = baseClaim(1L, "EMP-1", "Mumbai", 1, LocalDate.of(2026, 12, 20));
        ReceiptFile rf1 = new ReceiptFile();
        rf1.setId(100L);
        rf1.setSha256Hash("abc123hash");
        ExpenseLineItem cab1 = line(1L, c1, "Uber", "U-1", LocalDate.of(2026, 12, 10),
                ExpenseCategory.LOCAL_TRAVEL, "Cab", "700", "700");
        cab1.setReceiptFile(rf1);
        c1.getLineItems().add(cab1);

        ExpenseClaim c2 = baseClaim(2L, "EMP-1", "Mumbai", 1, LocalDate.of(2026, 12, 20));
        ReceiptFile rf2 = new ReceiptFile();
        rf2.setId(101L);
        rf2.setSha256Hash("abc123hash");
        ExpenseLineItem cab2 = line(2L, c2, "Uber", "U-1", LocalDate.of(2026, 12, 10),
                ExpenseCategory.LOCAL_TRAVEL, "Cab duplicate", "700", "700");
        cab2.setReceiptFile(rf2);
        c2.getLineItems().add(cab2);

        engine.auditClaimsInMemory(List.of(c1, c2), settings, List.of());

        assertEquals(AuditOutcome.WITHIN_POLICY, cab1.getAuditOutcome());
        assertEquals(AuditOutcome.POSSIBLE_DUPLICATE, cab2.getAuditOutcome());
        assertEquals(1L, cab2.getDuplicateOfClaimId());
    }

    @Test
    void testStaleFlightLaundryAndFinanceHeadThreshold() {
        ExpenseClaim claim = baseClaim(1L, "EMP-3", "Indore", 2, LocalDate.of(2026, 12, 20));

        ExpenseLineItem stale = line(1L, claim, "CCD", "C-1", LocalDate.of(2026, 10, 10),
                ExpenseCategory.MEALS, "Coffee", "250", "250");
        ExpenseLineItem flight = line(2L, claim, "IndiGo", "F-1", LocalDate.of(2026, 12, 10),
                ExpenseCategory.INTERCITY_TRAVEL, "Flight", "12000", "12000");
        flight.setTravelMode("AIR");
        flight.setTravelClass("ECONOMY");
        ExpenseLineItem laundry = line(3L, claim, "FabFresh", "L-1", LocalDate.of(2026, 12, 11),
                ExpenseCategory.LAUNDRY, "Laundry", "350", "350");
        ExpenseLineItem bigHotel = line(4L, claim, "Indore Stay", "H-1", LocalDate.of(2026, 12, 10),
                ExpenseCategory.HOTEL, "2 nights", "4500", "14000");
        bigHotel.setCompanyGstinPresent(true);
        bigHotel.setEmployeeNameOnInvoice(true);

        claim.getLineItems().addAll(List.of(stale, flight, laundry, bigHotel));

        engine.auditClaimsInMemory(List.of(claim), settings, List.of());

        assertEquals(AuditOutcome.NEEDS_INFO, stale.getAuditOutcome());
        assertEquals(AuditOutcome.NEEDS_INFO, flight.getAuditOutcome());
        assertEquals(AuditOutcome.NOT_REIMBURSABLE, laundry.getAuditOutcome());
        assertTrue(claim.isRequiresFinanceHead(), "Total claimed > 25000 should require Finance Head");
    }

    @Test
    void testDynamicCustomRuleEvaluatesImmediately() {
        ExpenseClaim claim = baseClaim(1L, "EMP-9", "Mumbai", 1, LocalDate.of(2026, 12, 20));
        ExpenseLineItem cab = line(1L, claim, "Uber", "U-9", LocalDate.of(2026, 12, 18),
                ExpenseCategory.LOCAL_TRAVEL, "Late night surge cab", "650", "650");
        claim.getLineItems().add(cab);

        DynamicRule rule = new DynamicRule();
        rule.setRuleName("Local Travel > 500 Flag");
        rule.setEnabled(true);
        rule.setTargetCategory("LOCAL_TRAVEL");
        rule.setTargetField("amountInclGst");
        rule.setOperator("GT");
        rule.setThresholdValue("500");
        rule.setOutcome(AuditOutcome.NEEDS_INFO);
        rule.setReasonMessage("Cab rides above 500 require manager justification");

        engine.auditClaimsInMemory(List.of(claim), settings, List.of(rule));

        assertEquals(AuditOutcome.NEEDS_INFO, cab.getAuditOutcome());
        assertTrue(cab.getAuditReason().contains("Local Travel > 500 Flag"));
    }

    @Test
    void testCitySpellingVariantTierResolutionReceiptMismatchAndGuestNameMismatch() {
        ExpenseClaim claim = baseClaim(1L, "EMP-6", "bengular", 2, LocalDate.of(2026, 12, 22));
        claim.setEmployeeName("YuvaRaj");

        ExpenseLineItem hotel = line(1L, claim, "Embassy Inn", "EMB-2773", LocalDate.of(2026, 12, 18),
                ExpenseCategory.HOTEL, "Room - Executive", "8571", "8999.55");
        hotel.setVendorCity("Hyderabad");
        hotel.setCompanyGstinPresent(true);
        hotel.setEmployeeNameOnInvoice(true);
        hotel.setGuestNameOnInvoice("P MD Rahim Khan");
        claim.getLineItems().add(hotel);

        engine.auditClaimsInMemory(List.of(claim), settings, List.of());

        // "bengular" resolves to Tier 1 (Bengaluru), not Tier 3
        assertEquals(CityTier.TIER_1, claim.getCityTier());
        // Receipt addressed in Hyderabad while claim city is bengular -> Needs info
        assertEquals(AuditOutcome.NEEDS_INFO, hotel.getAuditOutcome());
        assertTrue(hotel.getAuditReason().contains("City mismatch"));

        // Fix claim city to Hyderabad -> now P3 guest name mismatch ("P MD Rahim Khan" vs "YuvaRaj") triggers
        claim.setCity("Hyderabad");
        engine.auditClaimsInMemory(List.of(claim), settings, List.of());
        assertEquals(AuditOutcome.NEEDS_INFO, hotel.getAuditOutcome());
        assertTrue(hotel.getAuditReason().contains("does not match employee"));

        // Match employee name -> now within Tier 1 ₹5,500/night cap (₹4,285.50/night)
        claim.setEmployeeName("P MD Rahim Khan");
        engine.auditClaimsInMemory(List.of(claim), settings, List.of());
        assertEquals(AuditOutcome.WITHIN_POLICY, hotel.getAuditOutcome());
    }

    @Test
    void testMultiViolationRejectedClaimExclusionGstMismatchAndPunctuatedDuplicates() {
        // 1. Multiple violations surfaced simultaneously (City mismatch + missing purpose + P3 missing GSTIN)
        ExpenseClaim c1 = baseClaim(1L, "EMP-10", "bengular", 2, LocalDate.of(2026, 12, 22));
        c1.setBusinessPurpose(null);
        ExpenseLineItem h1 = line(1L, c1, "EMBASSY.INN", "EMB-2773", LocalDate.of(2026, 12, 18),
                ExpenseCategory.HOTEL, "Room", "8571.00", "8999.55");
        h1.setGstAmount(new BigDecimal("428.55"));
        h1.setVendorCity("Hyderabad");
        h1.setCompanyGstinPresent(false);
        h1.setEmployeeNameOnInvoice(true);
        c1.getLineItems().add(h1);

        // 2. Punctuated OCR vendor variant matches same bill number across claims
        ExpenseClaim c2 = baseClaim(2L, "EMP-10", "Hyderabad", 2, LocalDate.of(2026, 12, 22));
        ExpenseLineItem h2 = line(2L, c2, "Embassy Inn", "EMB 2773", LocalDate.of(2026, 12, 18),
                ExpenseCategory.HOTEL, "Room copy", "8571.00", "8999.55");
        c2.getLineItems().add(h2);

        // 3. Rejected claim should NOT trigger duplicate or consume daily meal cap for resubmitted bill
        ExpenseClaim rejected = baseClaim(3L, "EMP-11", "Hyderabad", 1, LocalDate.of(2026, 12, 22));
        rejected.setStatus(ClaimStatus.REJECTED);
        ExpenseLineItem badMeal = line(3L, rejected, "Spice Hub", "SH-10", LocalDate.of(2026, 12, 19),
                ExpenseCategory.MEALS, "Lunch", "800", "840");
        rejected.getLineItems().add(badMeal);

        ExpenseClaim resubmitted = baseClaim(4L, "EMP-11", "Hyderabad", 1, LocalDate.of(2026, 12, 22));
        ExpenseLineItem goodMeal = line(4L, resubmitted, "Spice Hub", "SH-10", LocalDate.of(2026, 12, 19),
                ExpenseCategory.MEALS, "Lunch", "800", "840");
        resubmitted.getLineItems().add(goodMeal);

        // 4. GST breakdown mismatch (800 + 40 != 1000)
        ExpenseClaim gstClaim = baseClaim(5L, "EMP-12", "Pune", 1, LocalDate.of(2026, 12, 22));
        ExpenseLineItem gstBad = line(5L, gstClaim, "Cafe Pune", "CP-1", LocalDate.of(2026, 12, 19),
                ExpenseCategory.MEALS, "Dinner", "800", "1000");
        gstBad.setGstAmount(new BigDecimal("40"));
        gstClaim.getLineItems().add(gstBad);

        engine.auditClaimsInMemory(List.of(c1, c2, rejected, resubmitted, gstClaim), settings, List.of());

        assertEquals(AuditOutcome.NEEDS_INFO, h1.getAuditOutcome());
        assertTrue(h1.getAuditReason().contains("City mismatch"));
        assertTrue(h1.getAuditReason().contains("P11:"));
        assertTrue(h1.getAuditReason().contains("P3: Hotel invoice is missing the company GSTIN"));

        assertEquals(AuditOutcome.POSSIBLE_DUPLICATE, h2.getAuditOutcome());
        assertEquals(AuditOutcome.WITHIN_POLICY, goodMeal.getAuditOutcome());
        assertEquals(0, badMeal.getApprovedAmount().compareTo(BigDecimal.ZERO));

        assertEquals(AuditOutcome.NEEDS_INFO, gstBad.getAuditOutcome());
        assertTrue(gstBad.getAuditReason().contains("GST breakdown mismatch"));
    }

    private ExpenseClaim baseClaim(Long id, String empId, String city, int nights, LocalDate subDate) {
        ExpenseClaim c = new ExpenseClaim();
        c.setId(id);
        c.setEmployeeId(empId);
        c.setEmployeeName("Test Employee");
        c.setCity(city);
        c.setNightsCount(nights);
        c.setSubmissionDate(subDate);
        c.setClaimMonth("2026-12");
        c.setBusinessPurpose("Client Visit");
        c.setLineItems(new ArrayList<>());
        return c;
    }

    private ExpenseLineItem line(Long id, ExpenseClaim claim, String vendor, String billNo, LocalDate date,
                                 ExpenseCategory cat, String desc, String excl, String incl) {
        ExpenseLineItem l = new ExpenseLineItem();
        l.setId(id);
        l.setClaim(claim);
        l.setVendorName(vendor);
        l.setBillNumber(billNo);
        l.setExpenseDate(date);
        l.setCategory(cat);
        l.setDescription(desc);
        l.setAmountExclGst(excl != null ? new BigDecimal(excl) : null);
        l.setAmountInclGst(incl != null ? new BigDecimal(incl) : null);
        l.setAmountInFigures(l.getAmountInclGst());
        l.setHasReceipt(true);
        return l;
    }
}
