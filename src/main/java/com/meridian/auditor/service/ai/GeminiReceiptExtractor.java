package com.meridian.auditor.service.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.meridian.auditor.dto.ExtractedReceiptData;
import com.meridian.auditor.dto.ExtractedReceiptData.ExtractedLineItem;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class GeminiReceiptExtractor {

    private static final Logger log = LoggerFactory.getLogger(GeminiReceiptExtractor.class);

    private final String apiKey;
    private final String model;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @org.springframework.beans.factory.annotation.Autowired
    public GeminiReceiptExtractor(
            RestClient.Builder restClientBuilder,
            ObjectMapper objectMapper,
            @Value("${gemini.api.key:}") String apiKey,
            @Value("${gemini.model:gemini-3.8-flash}") String model,
            @Value("${gemini.api.base-url:https://generativelanguage.googleapis.com/v1beta/models}") String baseUrl) {
        this.apiKey = apiKey != null ? apiKey.trim() : "";
        this.model = model;
        this.objectMapper = objectMapper;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(15));
        factory.setReadTimeout(Duration.ofSeconds(45));

        this.restClient = restClientBuilder
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }

    GeminiReceiptExtractor(RestClient restClient, ObjectMapper objectMapper, String apiKey, String model) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
        this.apiKey = apiKey != null ? apiKey.trim() : "";
        this.model = model;
    }

    public boolean isGeminiConfigured() {
        return !apiKey.isBlank();
    }

    public ExtractedReceiptData extract(byte[] fileBytes, String mimeType, String filename, String employeeNote) {
        if (isGeminiConfigured() && fileBytes != null && fileBytes.length > 0) {
            try {
                return callGeminiApi(fileBytes, normalizeMimeType(mimeType, filename), employeeNote);
            } catch (Exception e) {
                log.warn("Gemini extraction failed for {}: {}. Falling back to offline mode.", filename, e.getMessage());
                return buildUnreadableOfflineResult(
                        employeeNote,
                        "Gemini extraction failed — running in offline mode. Please enter unreadable amounts and dates manually."
                );
            }
        }
        return extractOfflineFallback(fileBytes, mimeType, filename, employeeNote);
    }

    private ExtractedReceiptData callGeminiApi(byte[] fileBytes, String mimeType, String employeeNote) throws Exception {
        String prompt = buildPrompt(employeeNote);
        String base64 = Base64.getEncoder().encodeToString(fileBytes);

        Map<String, Object> body = Map.of(
                "contents", List.of(Map.of(
                        "parts", List.of(
                                Map.of("text", prompt),
                                Map.of("inline_data", Map.of(
                                        "mime_type", mimeType,
                                        "data", base64
                                ))
                        )
                )),
                "generationConfig", Map.of(
                        "temperature", 0.1,
                        "response_mime_type", "application/json"
                )
        );

        String responseJson = restClient.post()
                .uri("/{model}:generateContent?key={key}", model, apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class);

        JsonNode root = objectMapper.readTree(responseJson);
        String text = root.path("candidates").path(0)
                .path("content").path("parts").path(0)
                .path("text").asText();

        if (text == null || text.isBlank()) {
            throw new IllegalStateException("Empty response from Gemini");
        }
        String cleaned = stripCodeFences(text);
        ExtractedReceiptData parsed = objectMapper.readValue(cleaned, ExtractedReceiptData.class);
        if (parsed.getItems() == null || parsed.getItems().isEmpty()) {
            ExtractedLineItem fallback = new ExtractedLineItem();
            fallback.setUnreadableFields(List.of("vendorName", "expenseDate", "amountInclGst"));
            fallback.setDescription("No readable line items detected");
            parsed.setItems(List.of(fallback));
        }
        return parsed;
    }

    private String buildPrompt(String employeeNote) {
        return """
                You are an accurate receipt data extractor for an Indian company expense auditor.
                The receipt may be an image or PDF in English, Hindi, Telugu, or mixed languages.
                Employee note (may also be in any language): "%s"

                RULES:
                1. NEVER guess or invent unreadable, blurry, faded, or cut-off fields.
                   If a field (especially vendorName, expenseDate, amountInclGst) is unreadable or missing, set it to null and add its field name to "unreadableFields".
                2. Translate Hindi/Telugu/regional text into English for vendorName, description, and translatedNote.
                3. If a single bill contains mixed categories (for example, a hotel bill with Room Tariff, Breakfast/Meal, and Alcohol/Beer/Minibar), split them into separate entries in "items".
                4. Extract BOTH numeric figures ("amountInFigures") and written amount in words converted to a number ("amountInWords") plus the raw words ("amountInWordsText") if printed on the receipt.
                5. Extract GST breakdown ("amountExclGst", "gstAmount", "amountInclGst") when available.
                6. For hotel bills, detect if breakfast is included (e.g. CP plan, "Incl. Breakfast", "Complimentary Breakfast"), whether company GSTIN is printed ("companyGstinPresent"), and whether the employee's name is printed ("employeeNameOnInvoice").
                7. Allowed values for "category": HOTEL, MEALS, CLIENT_MEALS, LOCAL_TRAVEL, INTERCITY_TRAVEL, LAUNDRY, ALCOHOL_TOBACCO_PERSONAL, OTHER.

                Return strictly valid JSON matching this schema:
                {
                  "detectedLanguage": "English|Hindi|Telugu|Mixed",
                  "translatedNote": "English translation of employee note or null",
                  "items": [
                    {
                      "vendorName": "string or null",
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
                """.formatted(employeeNote != null ? employeeNote.replace("\"", "'") : "");
    }

    /**
     * Offline extraction fallback (no hardcoded or sample values):
     * 1. Parses literal embedded PDF text if the uploaded file is a text-based PDF.
     * 2. Otherwise flags core fields as unreadable (Needs info) so Anita enters them manually instead of guessing.
     */
    ExtractedReceiptData extractOfflineFallback(byte[] fileBytes, String mimeType, String filename, String employeeNote) {
        String lowerName = filename != null ? filename.toLowerCase() : "";

        // Try PDF text extraction for generic text-based PDFs
        if (fileBytes != null && (lowerName.endsWith(".pdf") || "application/pdf".equalsIgnoreCase(mimeType))) {
            try (PDDocument doc = Loader.loadPDF(fileBytes)) {
                String text = new PDFTextStripper().getText(doc);
                if (text != null && !text.isBlank()) {
                    ExtractedReceiptData pdfResult = parsePlainTextReceipt(text, employeeNote);
                    pdfResult.setOfflineMode(true);
                    pdfResult.setWarningMessage("Running in offline mode (PDF text parser). Please review unreadable or missing fields.");
                    return pdfResult;
                }
            } catch (Exception e) {
                log.debug("PDF text fallback failed for {}: {}", filename, e.getMessage());
            }
        }

        return buildUnreadableOfflineResult(
                employeeNote,
                "Running in offline mode (Gemini extraction unavailable). Please enter unreadable amounts and dates manually."
        );
    }

    private ExtractedReceiptData buildUnreadableOfflineResult(String employeeNote, String warningMessage) {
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

    private ExtractedReceiptData parsePlainTextReceipt(String text, String employeeNote) {
        ExtractedReceiptData data = new ExtractedReceiptData();
        data.setDetectedLanguage("English (PDF Text)");
        data.setTranslatedNote(employeeNote);

        ExtractedLineItem item = new ExtractedLineItem();
        item.setVendorName(extractRegex(text, "(?im)^(?:Vendor|Hotel|Merchant|Restaurant|Airline)\\s*[:\\-]\\s*(.+)$"));
        item.setBillNumber(extractRegex(text, "(?im)(?:Bill|Invoice|Receipt|PNR)\\s*(?:No\\.?|Number|#)?\\s*[:\\-]\\s*([A-Z0-9\\-/]+)"));
        item.setExpenseDate(extractRegex(text, "(\\d{4}-\\d{2}-\\d{2})"));

        String totalStr = extractRegex(text, "(?im)(?:Grand\\s*Total|Total\\s*Amount|Total|Amount\\s*Paid)\\s*[:\\-]?\\s*(?:Rs\\.?|INR|₹)?\\s*([0-9,]+(?:\\.[0-9]{1,2})?)");
        String exclStr = extractRegex(text, "(?im)(?:Subtotal|Base\\s*Fare|Room\\s*Tariff|Excl\\.?\\s*GST)\\s*[:\\-]?\\s*(?:Rs\\.?|INR|₹)?\\s*([0-9,]+(?:\\.[0-9]{1,2})?)");
        String gstStr = extractRegex(text, "(?im)(?:GST|Tax)\\s*[:\\-]?\\s*(?:Rs\\.?|INR|₹)?\\s*([0-9,]+(?:\\.[0-9]{1,2})?)");

        BigDecimal total = parseAmount(totalStr);
        BigDecimal excl = parseAmount(exclStr);
        BigDecimal gst = parseAmount(gstStr);
        if (total == null && excl != null) {
            total = gst != null ? excl.add(gst) : excl;
        }

        item.setAmountInclGst(total);
        item.setAmountInFigures(total);
        item.setAmountExclGst(excl);
        item.setGstAmount(gst);
        item.setDescription("Extracted from PDF text");
        item.setCategory(inferCategory(text));

        List<String> unreadable = new ArrayList<>();
        if (item.getVendorName() == null) unreadable.add("vendorName");
        if (item.getExpenseDate() == null) unreadable.add("expenseDate");
        if (item.getAmountInclGst() == null) unreadable.add("amountInclGst");
        item.setUnreadableFields(unreadable);
        item.setConfidence(unreadable.isEmpty() ? 0.85 : 0.45);

        data.setItems(List.of(item));
        return data;
    }

    private String normalizeMimeType(String mimeType, String filename) {
        if (mimeType != null && !mimeType.isBlank() && !mimeType.equals("application/octet-stream")) {
            return mimeType;
        }
        String lower = filename != null ? filename.toLowerCase() : "";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }

    private String stripCodeFences(String text) {
        String trimmed = text.trim();
        if (trimmed.startsWith("```")) {
            trimmed = trimmed.replaceFirst("^```[a-zA-Z]*\\s*", "");
            trimmed = trimmed.replaceFirst("\\s*```$", "");
        }
        return trimmed.trim();
    }

    private String extractRegex(String text, String pattern) {
        Matcher m = Pattern.compile(pattern).matcher(text);
        if (m.find() && m.groupCount() >= 1) {
            return m.group(1).trim();
        }
        return null;
    }

    private BigDecimal parseAmount(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return new BigDecimal(raw.replace(",", "").trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String inferCategory(String text) {
        String lower = text.toLowerCase();
        if (lower.contains("hotel") || lower.contains("tariff") || lower.contains("check-in")) return "HOTEL";
        if (lower.contains("indigo") || lower.contains("airlines") || lower.contains("flight") || lower.contains("irctc")) return "INTERCITY_TRAVEL";
        if (lower.contains("uber") || lower.contains("ola") || lower.contains("metro") || lower.contains("cab")) return "LOCAL_TRAVEL";
        if (lower.contains("laundry")) return "LAUNDRY";
        if (lower.contains("beer") || lower.contains("whisky") || lower.contains("minibar") || lower.contains("alcohol")) return "ALCOHOL_TOBACCO_PERSONAL";
        if (lower.contains("restaurant") || lower.contains("cafe") || lower.contains("lunch") || lower.contains("dinner") || lower.contains("breakfast")) return "MEALS";
        return "OTHER";
    }
}
