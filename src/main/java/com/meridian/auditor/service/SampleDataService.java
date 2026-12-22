package com.meridian.auditor.service;

import com.meridian.auditor.entity.ExpenseClaim;
import com.meridian.auditor.repository.ExpenseClaimRepository;
import jakarta.annotation.PostConstruct;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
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

        // Claim 1: Rahul Sharma (Bengaluru, Tier 1, 2 nights) - Hotel w/ alcohol & breakfast, overlapping breakfast, Hindi+Telugu meals breaking daily cap, blurry receipt, words mismatch, cab
        claimService.createClaimFromUploads(
                "EMP-101", "Rahul Sharma", "Acme Corp Architecture Workshop", "Bengaluru",
                subDate, 2, "కస్టమర్ మీటింగ్ భోజనం మరియు హోటల్ బిల్లు (Client visit meals & hotel)",
                List.of(
                        asMultipart("sample_01_hotel_split.png", "image/png"),
                        asMultipart("sample_02_breakfast_overlap.png", "image/png"),
                        asMultipart("sample_03_meal_lunch_hindi.png", "image/png"),
                        asMultipart("sample_04_meal_dinner_telugu.png", "image/png"),
                        asMultipart("sample_05_blurry_missing.png", "image/png"),
                        asMultipart("sample_06_words_mismatch.png", "image/png"),
                        asMultipart("sample_07_duplicate_cab.png", "image/png")
                ),
                true, "Auto rickshaw from station (no receipt)", new BigDecimal("180"), LocalDate.of(2026, 12, 11), "LOCAL_TRAVEL"
        );

        // Claim 2: Rahul Sharma second claim (uploads the same cab bill again + flight > 10k + client dinner > 1500/head + laundry on 2-night trip -> also pushes Rahul > 25k/month!)
        claimService.createClaimFromUploads(
                "EMP-101", "Rahul Sharma", "Acme Corp Executive Demo", "Bengaluru",
                subDate, 2, "Follow-up visit flight, client dinner & laundry",
                List.of(
                        asMultipart("sample_07_duplicate_cab.png", "image/png"),
                        asMultipart("sample_09_client_dinner.pdf", "application/pdf"),
                        asMultipart("sample_10_flight_no_approval.pdf", "application/pdf"),
                        asMultipart("sample_11_laundry_short_trip.png", "image/png")
                ),
                false, null, null, null, null
        );

        // Claim 3: Neha Verma (Jaipur, Tier 2, 1 night) - Stale receipt + Hotel missing GSTIN
        claimService.createClaimFromUploads(
                "EMP-204", "Neha Verma", "Jaipur Campus Hiring Drive", "Jaipur",
                subDate, 1, "Pre-sales & hiring visit receipts",
                List.of(
                        asMultipart("sample_08_stale_receipt.png", "image/png"),
                        asMultipart("sample_12_hotel_missing_gstin.png", "image/png")
                ),
                false, null, null, null, null
        );
    }

    private MultipartFile asMultipart(String filename, String contentType) throws IOException {
        Path p = sampleDir.resolve(filename);
        byte[] bytes = Files.readAllBytes(p);
        return new InMemoryMultipartFile(filename, contentType, bytes);
    }

    private static class InMemoryMultipartFile implements MultipartFile {
        private final String filename;
        private final String contentType;
        private final byte[] bytes;

        InMemoryMultipartFile(String filename, String contentType, byte[] bytes) {
            this.filename = filename;
            this.contentType = contentType;
            this.bytes = bytes;
        }

        @Override public String getName() { return "files"; }
        @Override public String getOriginalFilename() { return filename; }
        @Override public String getContentType() { return contentType; }
        @Override public boolean isEmpty() { return bytes.length == 0; }
        @Override public long getSize() { return bytes.length; }
        @Override public byte[] getBytes() { return bytes; }
        @Override public java.io.InputStream getInputStream() { return new java.io.ByteArrayInputStream(bytes); }
        @Override public void transferTo(java.io.File dest) throws IOException { Files.write(dest.toPath(), bytes); }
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
