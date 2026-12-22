package com.meridian.auditor.service.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.meridian.auditor.dto.ExtractedReceiptData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.openai.api.ResponseFormat;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Extracts structured receipt fields via Spring AI {@link ChatClient} backed by
 * Groq's OpenAI-compatible Chat Completions endpoint ({@link OpenAiChatModel}).
 * AI only reads the receipt; Java ({@code PolicyAuditEngine}) decides every policy outcome.
 */
@Service
public class GroqReceiptExtractor {

    private static final Logger log = LoggerFactory.getLogger(GroqReceiptExtractor.class);

    private final String apiKey;
    private final String model;
    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public GroqReceiptExtractor(
            RestClient.Builder restClientBuilder,
            ObjectMapper objectMapper,
            @Value("${groq.api.key:}") String apiKey,
            @Value("${groq.model:qwen/qwen3.8-27b}") String model,
            @Value("${groq.api.url:https://api.groq.com/openai/v1/chat/completions}") String apiUrl) {
        this(restClientBuilder, objectMapper, apiKey, model, apiUrl, true);
    }

    private GroqReceiptExtractor(
            RestClient.Builder restClientBuilder,
            ObjectMapper objectMapper,
            String apiKey,
            String model,
            String apiUrl,
            boolean configureTimeouts) {
        RestClient.Builder clientBuilder = restClientBuilder;
        if (configureTimeouts) {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(Duration.ofSeconds(15));
            factory.setReadTimeout(Duration.ofSeconds(45));
            clientBuilder = restClientBuilder.requestFactory(factory);
        }
        this.apiKey = apiKey != null ? apiKey.trim() : "";
        this.model = model;
        this.objectMapper = objectMapper;
        this.chatClient = buildChatClient(clientBuilder, this.apiKey, model, apiUrl);
    }

    static GroqReceiptExtractor forTest(
            RestClient.Builder restClientBuilder,
            ObjectMapper objectMapper,
            String apiKey,
            String model,
            String apiUrl) {
        // Keep test-supplied RestClient.Builder requestFactory intact (e.g. MockRestServiceServer).
        return new GroqReceiptExtractor(restClientBuilder, objectMapper, apiKey, model, apiUrl, false);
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

            String prompt = ReceiptExtractionSupport.buildPrompt(employeeNote, pdfText);
            if (!images.isEmpty()) {
                try {
                    return callGroqViaSpringAi(images, prompt);
                } catch (NonTransientAiException ntae) {
                    if (!pdfText.isBlank() && isBadRequest(ntae)) {
                        log.info("Groq model {} rejected image payload ({}); retrying with extracted PDF text.", model, ntae.getMessage());
                        return callGroqViaSpringAi(List.of(), prompt);
                    }
                    throw ntae;
                }
            } else if (!pdfText.isBlank()) {
                return callGroqViaSpringAi(List.of(), prompt);
            }
            throw new IllegalStateException("No readable image or text content in file");
        } catch (Exception e) {
            log.warn("Groq extraction via Spring AI failed for {} using model {}: {}. Falling back to offline mode.",
                    filename, model, e.getMessage());
            String msg = e.getMessage() != null && e.getMessage().startsWith("429")
                    ? "Groq rate limit reached — running in offline mode. Wait ~10s and retry, or enter unreadable amounts and dates manually."
                    : "Groq extraction failed — running in offline mode. Please enter unreadable amounts and dates manually.";
            return ReceiptExtractionSupport.buildUnreadableOfflineResult(employeeNote, msg);
        }
    }

    private ExtractedReceiptData callGroqViaSpringAi(List<ImagePayload> images, String prompt) throws Exception {
        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(model)
                .temperature(0.1)
                .responseFormat(ResponseFormat.builder().type(ResponseFormat.Type.JSON_OBJECT).build())
                .build();

        String content = chatClient.prompt()
                .options(options)
                .user(userSpec -> {
                    userSpec.text(prompt);
                    for (ImagePayload img : images) {
                        MimeType mt = MimeTypeUtils.parseMimeType(img.mimeType());
                        userSpec.media(mt, new ByteArrayResource(img.bytes()));
                    }
                })
                .call()
                .content();

        return ReceiptExtractionSupport.parseAiJson(objectMapper, content);
    }

    private static ChatClient buildChatClient(
            RestClient.Builder restClientBuilder,
            String apiKey,
            String model,
            String apiUrl) {
        Endpoint endpoint = splitEndpoint(apiUrl);
        String effectiveKey = (apiKey == null || apiKey.isBlank()) ? "offline-mode" : apiKey;

        OpenAiApi openAiApi = OpenAiApi.builder()
                .baseUrl(endpoint.baseUrl())
                .completionsPath(endpoint.completionsPath())
                .apiKey(effectiveKey)
                .restClientBuilder(restClientBuilder)
                .build();

        // Single attempt so offline fallback happens immediately without multi-second retry backoff.
        OpenAiChatModel chatModel = OpenAiChatModel.builder()
                .openAiApi(openAiApi)
                .defaultOptions(OpenAiChatOptions.builder().model(model).temperature(0.1).build())
                .retryTemplate(RetryTemplate.builder().maxAttempts(1).build())
                .build();

        return ChatClient.builder(chatModel).build();
    }

    private static Endpoint splitEndpoint(String apiUrl) {
        if (apiUrl == null || apiUrl.isBlank()) {
            return new Endpoint("https://api.groq.com/openai", "/v1/chat/completions");
        }
        String trimmed = apiUrl.trim();
        if (trimmed.endsWith("/v1/chat/completions")) {
            String base = trimmed.substring(0, trimmed.length() - "/v1/chat/completions".length());
            return new Endpoint(base.isEmpty() ? "https://api.groq.com/openai" : base, "/v1/chat/completions");
        }
        if (trimmed.endsWith("/chat/completions")) {
            String base = trimmed.substring(0, trimmed.length() - "/chat/completions".length());
            return new Endpoint(base.isEmpty() ? "https://api.groq.com/openai/v1" : base, "/chat/completions");
        }
        URI uri = URI.create(trimmed);
        String base = uri.getScheme() + "://" + uri.getAuthority();
        String path = (uri.getRawPath() == null || uri.getRawPath().isBlank()) ? "/v1/chat/completions" : uri.getRawPath();
        return new Endpoint(base, path);
    }

    private static boolean isBadRequest(NonTransientAiException e) {
        String msg = e.getMessage();
        return msg != null && msg.startsWith("400");
    }

    private record Endpoint(String baseUrl, String completionsPath) {}

    private record ImagePayload(String mimeType, byte[] bytes) {}
}
