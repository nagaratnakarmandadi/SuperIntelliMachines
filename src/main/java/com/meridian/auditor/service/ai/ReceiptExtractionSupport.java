package com.meridian.auditor.service.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.meridian.auditor.dto.ExtractedReceiptData;
import com.meridian.auditor.dto.ExtractedReceiptData.ExtractedLineItem;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Shared prompt, JSON parsing, PDF rendering, and offline-fallback helpers used by AI extractors.
 */
final class ReceiptExtractionSupport {

    private ReceiptExtractionSupport() {
    }

    static String buildPrompt(String employeeNote, String embeddedPdfText) {
        String pdfSection = (embeddedPdfText != null && !embeddedPdfText.isBlank())
                ? "\nEmbedded PDF text (use alongside visual content):\n\"\"\"\n" + embeddedPdfText.trim() + "\n\"\"\"\n"
                : "";

        return """
                You are an accurate receipt data extractor for an Indian company expense auditor.
                The receipt may be an image or PDF in English, Hindi, Telugu, or mixed languages.
                Employee note (may also be in any language): "%s"
                %s
                RULES:
                1. NEVER guess or invent unreadable, blurry, faded, or cut-off fields.
                   If a field (especially vendorName, expenseDate, amountInclGst) is unreadable or missing, set it to null and add its field name to "unreadableFields".
                2. Translate Hindi/Telugu/regional text into English for vendorName, description, and translatedNote.
                3. If a single bill contains mixed categories (for example, a hotel bill with Room Tariff, Breakfast/Meal, and Alcohol/Beer/Minibar), split them into separate entries in "items".
                4. Extract BOTH numeric figures ("amountInFigures") and written amount in words converted to a number ("amountInWords") plus the raw words ("amountInWordsText") if printed on the receipt.
                5. Extract GST breakdown ("amountExclGst", "gstAmount", "amountInclGst") when available.
                6. For hotel bills, detect if breakfast is included (e.g. CP plan, "Incl. Breakfast", "Complimentary Breakfast"), whether the claiming company's buyer GSTIN is printed ("companyGstinPresent" - ignore the vendor/hotel's own GSTIN), whether a guest/employee name is printed ("employeeNameOnInvoice"), and copy the printed guest/customer name verbatim into "guestNameOnInvoice".
                7. Extract "vendorCity" strictly from the vendor's printed address on the bill (for example "Hyderabad", "Bengaluru", "Mumbai"). If no city appears on the receipt, set "vendorCity" to null. Never guess it from the note.
                8. Extract "nightsCount" for hotel bills when stay duration/no. of days or check-in/check-out dates are printed (e.g. 2 for "2 Days"), otherwise null.
                9. Allowed values for "category": HOTEL, MEALS, CLIENT_MEALS, LOCAL_TRAVEL, INTERCITY_TRAVEL, LAUNDRY, ALCOHOL_TOBACCO_PERSONAL, OTHER.

                Return strictly valid JSON matching this schema:
                {
                  "detectedLanguage": "English|Hindi|Telugu|Mixed",
                  "translatedNote": "English translation of employee note or null",
                  "items": [
                    {
                      "vendorName": "string or null",
                      "vendorCity": "string or null",
                      "billNumber": "string or null",
                      "expenseDate": "YYYY-MM-DD or null",
                      "category": "HOTEL|MEALS|CLIENT_MEALS|LOCAL_TRAVEL|INTERCITY_TRAVEL|LAUNDRY|ALCOHOL_TOBACCO_PERSONAL|OTHER",
                      "description": "concise English description",
                      "amountExclGst": number or null,
                      "gstAmount": number or null,
                      "amountInclGst": number or null,
                      "amountInFigures": number or null,
                      "amountInWords": number or null,
                      "amountInWordsText": "string or null",
                      "includesBreakfast": boolean,
                      "isBreakfastMeal": boolean,
                      "companyGstinPresent": boolean,
                      "employeeNameOnInvoice": boolean,
                      "guestNameOnInvoice": "string or null",
                      "nightsCount": integer or null,
                      "attendeeCount": integer or null,
                      "attendeeNames": "string or null",
                      "travelMode": "AIR|TRAIN|CAB|AUTO|METRO|OTHER|null",
                      "travelClass": "ECONOMY|BUSINESS|FIRST|1AC|2AC|3AC|SLEEPER|null",
                      "priorApprovalRef": "string or null",
                      "confidence": number between 0 and 1,
                      "unreadableFields": ["fieldName"]
                    }
                  ]
                }
                """.formatted(
                employeeNote != null ? employeeNote.replace("\"", "'") : "",
                pdfSection
        );
    }

    static ExtractedReceiptData parseAiJson(ObjectMapper objectMapper, String rawText) throws Exception {
        if (rawText == null || rawText.isBlank()) {
            throw new IllegalStateException("Empty response from AI extractor");
        }
        String cleaned = stripThinkAndFences(rawText);
        ExtractedReceiptData parsed = objectMapper.readValue(cleaned, ExtractedReceiptData.class);
        if (parsed.getItems() == null || parsed.getItems().isEmpty()) {
            ExtractedLineItem fallback = new ExtractedLineItem();
            fallback.setUnreadableFields(new ArrayList<>(List.of("vendorName", "expenseDate", "amountInclGst")));
            fallback.setDescription("No readable line items detected");
            parsed.setItems(List.of(fallback));
        }
        return parsed;
    }

    static ExtractedReceiptData buildUnreadableOfflineResult(String employeeNote, String warningMessage) {
        ExtractedReceiptData data = new ExtractedReceiptData();
        data.setDetectedLanguage("Offline Mode");
        data.setTranslatedNote(employeeNote);
        data.setOfflineMode(true);
        data.setWarningMessage(warningMessage);
        ExtractedLineItem item = new ExtractedLineItem();
        item.setDescription("Extraction unavailable in offline mode — manual entry required");
        item.setConfidence(0.0);
        item.setUnreadableFields(new ArrayList<>(List.of("vendorName", "expenseDate", "amountInclGst")));
        data.setItems(List.of(item));
        return data;
    }

    static String extractPdfText(byte[] fileBytes) {
        if (fileBytes == null || fileBytes.length == 0) return "";
        try (PDDocument doc = Loader.loadPDF(fileBytes)) {
            String text = new PDFTextStripper().getText(doc);
            return text != null ? text.trim() : "";
        } catch (Exception e) {
            return "";
        }
    }

    static List<byte[]> renderPdfPagesAsPng(byte[] pdfBytes, int maxPages) {
        List<byte[]> pages = new ArrayList<>();
        if (pdfBytes == null || pdfBytes.length == 0) return pages;
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            PDFRenderer renderer = new PDFRenderer(doc);
            int limit = Math.min(doc.getNumberOfPages(), maxPages);
            for (int i = 0; i < limit; i++) {
                BufferedImage img = renderer.renderImageWithDPI(i, 150);
                try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    ImageIO.write(img, "png", out);
                    pages.add(out.toByteArray());
                }
            }
        } catch (IOException ignored) {
        }
        return pages;
    }

    static boolean isPdf(String mimeType, String filename) {
        String lower = filename != null ? filename.toLowerCase() : "";
        return lower.endsWith(".pdf") || "application/pdf".equalsIgnoreCase(mimeType);
    }

    static String normalizeMimeType(String mimeType, String filename) {
        if (mimeType != null && !mimeType.isBlank() && !mimeType.equals("application/octet-stream")) {
            return mimeType;
        }
        String lower = filename != null ? filename.toLowerCase() : "";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }

    private static String stripThinkAndFences(String text) {
        String trimmed = text.trim();
        // Strip <think>...</think> reasoning blocks if returned by Qwen models
        trimmed = trimmed.replaceAll("(?s)<think>.*?</think>", "").trim();
        if (trimmed.startsWith("```")) {
            trimmed = trimmed.replaceFirst("^```[a-zA-Z]*\\s*", "");
            trimmed = trimmed.replaceFirst("\\s*```$", "");
        }
        return trimmed.trim();
    }
}
