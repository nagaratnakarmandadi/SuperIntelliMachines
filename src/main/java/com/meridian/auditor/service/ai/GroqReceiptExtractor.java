package com.meridian.auditor.service.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.meridian.auditor.dto.ExtractedReceiptData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.util.*;

@Service
public class GroqReceiptExtractor {

    private static final Logger log = LoggerFactory.getLogger(GroqReceiptExtractor.class);

    private final String apiKey;
    private final String model;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public GroqReceiptExtractor(
            RestClient.Builder restClientBuilder,
            ObjectMapper objectMapper,
            @Value("${groq.api.key:}") String apiKey,
            @Value("${groq.model:qwen/qwen3.8-27b}") String model,
            @Value("${groq.api.url:https://api.groq.com/openai/v1/chat/completions}") String apiUrl) {
        this.apiKey = apiKey != null ? apiKey.trim() : "";
        this.model = model;
        this.objectMapper = objectMapper;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(15));
        factory.setReadTimeout(Duration.ofSeconds(45));

        this.restClient = restClientBuilder
                .baseUrl(apiUrl)
                .requestFactory(factory)
                .build();
    }

    GroqReceiptExtractor(RestClient restClient, ObjectMapper objectMapper, String apiKey, String model) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
        this.apiKey = apiKey != null ? apiKey.trim() : "";
        this.model = model;
    }

    public boolean isConfigured() {
        return !apiKey.isBlank();
    }

    public String getModel() {
        return model;
    }

    public ExtractedReceiptData extract(byte[] fileBytes, String mimeType, String filename, String employeeNote) {
        if (!isConfigured() || fileBytes == null || fileBytes.length == 0) {
            return ReceiptExtractionSupport.buildUnreadableOfflineResult(
                    employeeNote,
                    "Running in offline mode (GROQ_API_KEY not configured). Please enter unreadable amounts and dates manually."
            );
        }

        boolean pdf = ReceiptExtractionSupport.isPdf(mimeType, filename);
        String pdfText = pdf ? ReceiptExtractionSupport.extractPdfText(fileBytes) : "";

        try {
            List<ImagePayload> images = new ArrayList<>();
            if (pdf) {
                for (byte[] pagePng : ReceiptExtractionSupport.renderPdfPagesAsPng(fileBytes, 2)) {
                    images.add(new ImagePayload("image/png", pagePng));
                }
            } else {
                String imgMime = ReceiptExtractionSupport.normalizeMimeType(mimeType, filename);
                images.add(new ImagePayload(imgMime, fileBytes));
            }

            if (!images.isEmpty()) {
                try {
                    return callGroqApi(images, ReceiptExtractionSupport.buildPrompt(employeeNote, pdfText));
                } catch (RestClientResponseException rce) {
                    // If the configured Groq model is text-only and rejects image_url, retry with extracted PDF text if available
                    if (rce.getStatusCode().value() == 400 && !pdfText.isBlank()) {
                        log.info("Groq model {} rejected image payload ({}); retrying with extracted PDF text.", model, rce.getResponseBodyAsString());
                        return callGroqApi(List.of(), ReceiptExtractionSupport.buildPrompt(employeeNote, pdfText));
                    }
                    throw rce;
                }
            } else if (!pdfText.isBlank()) {
                return callGroqApi(List.of(), ReceiptExtractionSupport.buildPrompt(employeeNote, pdfText));
            }
            throw new IllegalStateException("No readable image or text content in file");
        } catch (Exception e) {
            String detail = (e instanceof RestClientResponseException rce)
                    ? rce.getStatusCode() + " " + rce.getResponseBodyAsString()
                    : e.getMessage();
            log.warn("Groq extraction failed for {} using model {}: {}. Falling back to offline mode.", filename, model, detail);
            return ReceiptExtractionSupport.buildUnreadableOfflineResult(
                    employeeNote,
                    "Groq extraction failed — running in offline mode. Please enter unreadable amounts and dates manually."
            );
        }
    }

    private ExtractedReceiptData callGroqApi(List<ImagePayload> images, String prompt) throws Exception {
        Object content;
        if (images.isEmpty()) {
            content = prompt;
        } else {
            List<Map<String, Object>> parts = new ArrayList<>();
            parts.add(Map.of("type", "text", "text", prompt));
            for (ImagePayload img : images) {
                String dataUrl = "data:" + img.mimeType() + ";base64," + Base64.getEncoder().encodeToString(img.bytes());
                parts.add(Map.of(
                        "type", "image_url",
                        "image_url", Map.of("url", dataUrl)
                ));
            }
            content = parts;
        }

        Map<String, Object> body = Map.of(
                "model", model,
                "temperature", 0.1,
                "response_format", Map.of("type", "json_object"),
                "messages", List.of(Map.of(
                        "role", "user",
                        "content", content
                ))
        );

        String responseJson = restClient.post()
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class);

        JsonNode root = objectMapper.readTree(responseJson);
        String text = root.path("choices").path(0)
                .path("message").path("content").asText();

        return ReceiptExtractionSupport.parseAiJson(objectMapper, text);
    }

    private record ImagePayload(String mimeType, byte[] bytes) {}
}
