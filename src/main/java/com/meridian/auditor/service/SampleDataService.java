package com.meridian.auditor.service;

import com.meridian.auditor.dto.ExtractedReceiptData;
import com.meridian.auditor.dto.ExtractedReceiptData.ExtractedLineItem;
import com.meridian.auditor.repository.ExpenseClaimRepository;
import com.meridian.auditor.service.ClaimService.DemoReceiptInput;
import jakarta.annotation.PostConstruct;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Generates a starter pack of 12 realistic receipt files (PNG + PDF) covering every
 * Track 3 edge case and lets Anita load them into the review queue in one click.
 */
@Service
public class SampleDataService {

    private final Path sampleDir;
    private final ClaimService claimService;
    private final ExpenseClaimRepository claimRepository;

    public SampleDataService(
            @Value("${auditor.sample-dir:./sample-receipts}") String sampleDirStr,
            ClaimService claimService,
            ExpenseClaimRepository claimRepository) {
        this.sampleDir = Paths.get(sampleDirStr).toAbsolutePath().normalize();
        this.claimService = claimService;
        this.claimRepository = claimRepository;
    }

    @PostConstruct
    public void ensureSampleFilesExist() {
        try {
            Files.createDirectories(sampleDir);
            createPng("sample_01_hotel_split.png", "HOTEL DECCAN GRAND (GSTIN: 29AABCM1234F1Z5)",
                    List.of("Guest: Rahul Sharma | Bill: HDG-2026-441", "Date: 2026-12-10 | 2 Nights (CP - Incl Breakfast)",
                            "Room Tariff: Rs. 10,600 + GST Rs. 1,272 = Rs. 11,872",
                            "In-room Minibar & 2x Kingfisher Beer: Rs. 950 + GST 171 = Rs. 1,121"));
            createPng("sample_02_breakfast_overlap.png", "UDUPI SAGAR CAFE",
                    List.of("Bill: USC-882 | Date: 2026-12-11 08:45 AM", "South Indian Breakfast & Filter Coffee",
                            "Subtotal: Rs. 320 | GST: Rs. 16 | Total: Rs. 336"));
            createPng("sample_03_meal_lunch_hindi.png", "ANNAPURNA BHOJANALAYA [HINDI RECEIPT]",
                    List.of("Bill: AB-119 | Date: 2026-12-12", "Item: Shakahari Thali + Sweet Lassi (Hindi Bill)",
                            "Total: Rs. 472.50 (incl. 5% GST)"));
            createPng("sample_04_meal_dinner_telugu.png", "BAWARCHI SPICE KITCHEN [TELUGU / MIXED]",
                    List.of("Bill: BSK-502 | Date: 2026-12-12", "Item: Chicken Biryani & Curries (Telugu/Mixed)",
                            "Total: Rs. 682.50 (Combined daily meals > Rs. 1,000!)"));
            createPng("sample_05_blurry_missing.png", "METRO FRESH MART [SMUDGED]",
                    List.of("Bill: MFM-?? | Date: [BLURRY / UNREADABLE]",
                            "Items: Snacks & Water", "Grand Total: [FADED THERMAL INK]"));
            createPng("sample_06_words_mismatch.png", "ROYAL DARBAR CATERING",
                    List.of("Bill: RDC-774 | Date: 2026-12-13",
                            "Amount in Figures: Rs. 800.00",
                            "Amount in Words: Rupees One Thousand Eight Hundred Only"));
            createPng("sample_07_duplicate_cab.png", "UBER INDIA RECEIPT",
                    List.of("Bill: UBR-90128 | Date: 2026-12-10",
                            "Airport Transfer -> Hotel Deccan Grand", "Total Paid: Rs. 714.00"));
            createPng("sample_08_stale_receipt.png", "CAFE COFFEE DAY",
                    List.of("Bill: CCD-104 | Date: 2026-10-15 (> 30 days old!)",
                            "Cappuccino & Veg Sandwich", "Total: Rs. 399.00"));
            createPdf("sample_09_client_dinner.pdf", "BARBEQUE NATION",
                    List.of("Invoice: BQN-3320 | Date: 2026-12-14",
                            "Client Dinner - Acme Corp (4 attendees)",
                            "Attendees: Rahul, Priya (Acme), Vikram (Acme), Anita",
                            "Subtotal: Rs. 6,800 | GST: Rs. 340 | Grand Total: Rs. 7,140"));
            createPdf("sample_10_flight_no_approval.pdf", "INDIGO AIRLINES E-TICKET",
                    List.of("PNR: 6E-PNR-8821 | Date: 2026-12-09",
                            "Route: BLR -> DEL | Class: ECONOMY",
                            "Base Fare: Rs. 11,800 | Tax: Rs. 590 | Total: Rs. 12,390",
                            "Prior Approval Ref: [NOT PROVIDED]"));
            createPng("sample_11_laundry_short_trip.png", "FABFRESH LAUNDRY",
                    List.of("Bill: FFL-209 | Date: 2026-12-11",
                            "Express Shirt & Trouser Pressing (2-night trip)", "Total: Rs. 350.00"));
            createPng("sample_12_hotel_missing_gstin.png", "PINEWOOD INN",
                    List.of("Bill: PWI-118 | Date: 2026-12-15 | 1 Night Deluxe",
                            "Guest: Neha Verma | Company GSTIN: [MISSING]",
                            "Room: Rs. 3,200 + GST Rs. 384 = Total Rs. 3,584"));
        } catch (IOException ignored) {
        }
    }

    public List<String> listSampleFilenames() {
        try {
            return Files.list(sampleDir)
                    .filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .sorted()
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    public Path resolveSampleFile(String filename) {
        if (filename == null || filename.contains("..")) return null;
        Path p = sampleDir.resolve(filename).normalize();
        return p.startsWith(sampleDir) && Files.exists(p) ? p : null;
    }

    public void loadDemoClaims() throws IOException {
        if (!claimRepository.findAll().isEmpty()) {
            return;
        }
        LocalDate subDate = LocalDate.of(2026, 12, 20);

        // Claim 1: Rahul Sharma (Bengaluru, Tier 1, 2 nights)
        claimService.createDemoClaim(
                "EMP-101", "Rahul Sharma", "Acme Corp Architecture Workshop", "Bengaluru",
                subDate, 2, "కస్టమర్ మీటింగ్ భోజనం మరియు హోటల్ బిల్లు (Client visit meals & hotel)",
                List.of(
                        demoInput("sample_01_hotel_split.png", "image/png"),
                        demoInput("sample_02_breakfast_overlap.png", "image/png"),
                        demoInput("sample_03_meal_lunch_hindi.png", "image/png"),
                        demoInput("sample_04_meal_dinner_telugu.png", "image/png"),
                        demoInput("sample_05_blurry_missing.png", "image/png"),
                        demoInput("sample_06_words_mismatch.png", "image/png"),
                        demoInput("sample_07_duplicate_cab.png", "image/png")
                ),
                true, "Auto rickshaw from station (no receipt)", new BigDecimal("180"), LocalDate.of(2026, 12, 11), "LOCAL_TRAVEL"
        );

        // Claim 2: Rahul Sharma second claim
        claimService.createDemoClaim(
                "EMP-101", "Rahul Sharma", "Acme Corp Executive Demo", "Bengaluru",
                subDate, 2, "Follow-up visit flight, client dinner & laundry",
                List.of(
                        demoInput("sample_07_duplicate_cab.png", "image/png"),
                        demoInput("sample_09_client_dinner.pdf", "application/pdf"),
                        demoInput("sample_10_flight_no_approval.pdf", "application/pdf"),
                        demoInput("sample_11_laundry_short_trip.png", "image/png")
                ),
                false, null, null, null, null
        );

        // Claim 3: Neha Verma (Jaipur, Tier 2, 1 night)
        claimService.createDemoClaim(
                "EMP-204", "Neha Verma", "Jaipur Campus Hiring Drive", "Jaipur",
                subDate, 1, "Pre-sales & hiring visit receipts",
                List.of(
                        demoInput("sample_08_stale_receipt.png", "image/png"),
                        demoInput("sample_12_hotel_missing_gstin.png", "image/png")
                ),
                false, null, null, null, null
        );
    }

    private DemoReceiptInput demoInput(String filename, String contentType) throws IOException {
        Path p = sampleDir.resolve(filename);
        byte[] bytes = Files.readAllBytes(p);
        return new DemoReceiptInput(filename, contentType, bytes, buildSampleExtraction(filename));
    }

    private ExtractedReceiptData buildSampleExtraction(String filename) {
        String lowerName = filename.toLowerCase();
        ExtractedReceiptData data = new ExtractedReceiptData();

        if (lowerName.contains("sample_01_hotel_split")) {
            ExtractedLineItem room = line("Hotel Deccan Grand", "HDG-2026-441", "2026-12-10", "HOTEL",
                    "2 nights Executive Room (CP - Breakfast Included)", "10600", "1272", "11872", 0.96);
            room.setIncludesBreakfast(true);
            room.setCompanyGstinPresent(true);
            room.setEmployeeNameOnInvoice(true);

            ExtractedLineItem bar = line("Hotel Deccan Grand", "HDG-2026-441", "2026-12-10", "ALCOHOL_TOBACCO_PERSONAL",
                    "In-room minibar & 2x Kingfisher Beer", "950", "171", "1121", 0.94);
            data.setItems(List.of(room, bar));
            return data;
        }
        if (lowerName.contains("sample_02_breakfast_overlap")) {
            ExtractedLineItem bfast = line("Udupi Sagar Cafe", "USC-882", "2026-12-11", "MEALS",
                    "South Indian Breakfast & Filter Coffee", "320", "16", "336", 0.95);
            bfast.setIsBreakfastMeal(true);
            data.setItems(List.of(bfast));
            return data;
        }
        if (lowerName.contains("sample_03_meal_lunch_hindi")) {
            data.setDetectedLanguage("Hindi (Demo)");
            data.setTranslatedNote("Lunch during client visit in Bengaluru (translated from Hindi)");
            data.setItems(List.of(line("Annapurna Bhojanalaya (Hindi Bill)", "AB-119", "2026-12-12", "MEALS",
                    "Thali Lunch & Lassi (translated from Hindi)", "450", "22.50", "472.50", 0.91)));
            return data;
        }
        if (lowerName.contains("sample_04_meal_dinner_telugu")) {
            data.setDetectedLanguage("Telugu / Mixed (Demo)");
            data.setTranslatedNote("Dinner after client demo (translated from Telugu)");
            data.setItems(List.of(line("Bawarchi Spice Kitchen (Telugu Bill)", "BSK-502", "2026-12-12", "MEALS",
                    "Biryani & Curries Dinner (translated from Telugu)", "650", "32.50", "682.50", 0.90)));
            return data;
        }
        if (lowerName.contains("sample_05_blurry_missing")) {
            ExtractedLineItem blurry = line("Metro Fresh Mart", "MFM-??", null, "MEALS",
                    "Smudged thermal receipt - date and total unreadable", null, null, null, 0.25);
            blurry.setUnreadableFields(new ArrayList<>(List.of("expenseDate", "amountInclGst")));
            data.setItems(List.of(blurry));
            return data;
        }
        if (lowerName.contains("sample_06_words_mismatch")) {
            ExtractedLineItem mismatch = line("Royal Darbar Catering", "RDC-774", "2026-12-13", "MEALS",
                    "Team snacks - figures and words mismatch on handwritten bill", "800", "0", "800", 0.65);
            mismatch.setAmountInFigures(new BigDecimal("800.00"));
            mismatch.setAmountInWords(new BigDecimal("1800.00"));
            mismatch.setAmountInWordsText("Rupees One Thousand Eight Hundred Only");
            data.setItems(List.of(mismatch));
            return data;
        }
        if (lowerName.contains("sample_07_duplicate_cab")) {
            ExtractedLineItem cab = line("Uber India", "UBR-90128", "2026-12-10", "LOCAL_TRAVEL",
                    "Airport transfer to hotel", "680", "34", "714", 0.97);
            cab.setTravelMode("CAB");
            data.setItems(List.of(cab));
            return data;
        }
        if (lowerName.contains("sample_08_stale_receipt")) {
            data.setItems(List.of(line("Cafe Coffee Day", "CCD-104", "2026-10-15", "MEALS",
                    "Coffee & sandwich during pre-sales visit", "380", "19", "399", 0.93)));
            return data;
        }
        if (lowerName.contains("sample_09_client_dinner")) {
            ExtractedLineItem client = line("Barbeque Nation", "BQN-3320", "2026-12-14", "CLIENT_MEALS",
                    "Client dinner with Acme Corp architecture team", "6800", "340", "7140", 0.96);
            client.setAttendeeCount(4);
            client.setAttendeeNames("Ravi Kumar, Priya Nair (Acme), Vikram S (Acme), Anita R");
            data.setItems(List.of(client));
            return data;
        }
        if (lowerName.contains("sample_10_flight_no_approval")) {
            ExtractedLineItem flight = line("IndiGo Airlines", "6E-PNR-8821", "2026-12-09", "INTERCITY_TRAVEL",
                    "BLR -> DEL Return Economy Ticket", "11800", "590", "12390", 0.98);
            flight.setTravelMode("AIR");
            flight.setTravelClass("ECONOMY");
            data.setItems(List.of(flight));
            return data;
        }
        if (lowerName.contains("sample_11_laundry_short_trip")) {
            data.setItems(List.of(line("FabFresh Laundry", "FFL-209", "2026-12-11", "LAUNDRY",
                    "Express shirt & trouser pressing", "350", "0", "350", 0.92)));
            return data;
        }
        if (lowerName.contains("sample_12_hotel_missing_gstin")) {
            ExtractedLineItem hotel = line("Pinewood Inn", "PWI-118", "2026-12-15", "HOTEL",
                    "1 night Deluxe Room", "3200", "384", "3584", 0.89);
            hotel.setCompanyGstinPresent(false);
            hotel.setEmployeeNameOnInvoice(true);
            data.setItems(List.of(hotel));
            return data;
        }
        return data;
    }

    private ExtractedLineItem line(String vendor, String billNo, String date, String category, String desc,
                                   String excl, String gst, String incl, double conf) {
        ExtractedLineItem item = new ExtractedLineItem();
        item.setVendorName(vendor);
        item.setBillNumber(billNo);
        item.setExpenseDate(date);
        item.setCategory(category);
        item.setDescription(desc);
        item.setAmountExclGst(excl != null ? new BigDecimal(excl) : null);
        item.setGstAmount(gst != null ? new BigDecimal(gst) : null);
        BigDecimal total = incl != null ? new BigDecimal(incl) : null;
        item.setAmountInclGst(total);
        item.setAmountInFigures(total);
        item.setConfidence(conf);
        return item;
    }

    private void createPng(String filename, String title, List<String> lines) throws IOException {
        Path target = sampleDir.resolve(filename);
        if (Files.exists(target)) return;

        BufferedImage img = new BufferedImage(760, 260, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(248, 250, 252));
        g.fillRect(0, 0, 760, 260);
        g.setColor(new Color(15, 23, 42));
        g.fillRect(0, 0, 760, 48);
        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.BOLD, 16));
        g.drawString(title, 20, 30);

        g.setColor(new Color(30, 41, 59));
        g.setFont(new Font("Monospaced", Font.PLAIN, 14));
        int y = 86;
        for (String line : lines) {
            g.drawString(line, 24, y);
            y += 32;
        }
        g.dispose();
        ImageIO.write(img, "png", target.toFile());
    }

    private void createPdf(String filename, String title, List<String> lines) throws IOException {
        Path target = sampleDir.resolve(filename);
        if (Files.exists(target)) return;

        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 15);
                cs.newLineAtOffset(50, 720);
                cs.showText(title);
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                for (String line : lines) {
                    cs.newLineAtOffset(0, -24);
                    cs.showText(line);
                }
                cs.endText();
            }
            doc.save(target.toFile());
        }
    }
}
