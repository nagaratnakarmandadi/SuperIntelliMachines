package com.meridian.auditor.service.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.meridian.auditor.dto.ExtractedReceiptData;
import com.meridian.auditor.dto.ExtractedReceiptData.ExtractedLineItem;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GroqReceiptExtractorTest {

    @Test
    void whenSpringAiGroqReturnsQwenThinkAndJson_extractsLineItemsCleanly() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        GroqReceiptExtractor extractor = GroqReceiptExtractor.forTest(
                builder,
                new ObjectMapper(),
                "test-groq-key",
                "qwen/qwen3.8-27b",
                "https://groq.test/openai/v1/chat/completions"
        );

        String groqResponse = """
                {
                  "id": "chatcmpl-test",
                  "object": "chat.completion",
                  "model": "qwen/qwen3.8-27b",
                  "choices": [
                    {
                      "index": 0,
                      "message": {
                        "role": "assistant",
                        "content": "<think>Reading receipt...</think>{\\"detectedLanguage\\":\\"Hindi\\",\\"translatedNote\\":\\"Lunch\\",\\"items\\":[{\\"vendorName\\":\\"Annapurna Dhaba\\",\\"billNumber\\":\\"AD-10\\",\\"expenseDate\\":\\"2026-12-18\\",\\"category\\":\\"MEALS\\",\\"description\\":\\"Thali Lunch\\",\\"amountExclGst\\":400,\\"gstAmount\\":20,\\"amountInclGst\\":420,\\"amountInFigures\\":420,\\"unreadableFields\\":[]}]}"
                      },
                      "finish_reason": "stop"
                    }
                  ]
                }
                """;

        server.expect(requestTo("https://groq.test/openai/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-groq-key"))
                .andExpect(content().string(containsString("\"model\":\"qwen/qwen3.8-27b\"")))
                .andExpect(content().string(containsString("data:image/png;base64,")))
                .andRespond(withSuccess(groqResponse, MediaType.APPLICATION_JSON));

        ExtractedReceiptData result = extractor.extract(
                new byte[]{1, 2, 3, 4},
                "image/png",
                "bill.png",
                "दोपहर का भोजन"
        );

        server.verify();
        assertFalse(result.isOfflineMode());
        assertEquals("Hindi", result.getDetectedLanguage());
        assertEquals(1, result.getItems().size());
        assertEquals("Annapurna Dhaba", result.getItems().get(0).getVendorName());
        assertEquals(0, new BigDecimal("420").compareTo(result.getItems().get(0).getAmountInclGst()));
    }

    @Test
    void whenSpringAiGroqFails_returnsOfflineModeWarningAndNullAmountsWithoutGuessing() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        GroqReceiptExtractor extractor = GroqReceiptExtractor.forTest(
                builder,
                new ObjectMapper(),
                "test-groq-key",
                "qwen/qwen3.8-27b",
                "https://groq.test/openai/v1/chat/completions"
        );

        server.expect(requestTo("https://groq.test/openai/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        ExtractedReceiptData result = extractor.extract(
                new byte[]{1, 2, 3, 4},
                "image/png",
                "sample_01_hotel_split.png",
                "Hotel bill"
        );

        server.verify();
        assertTrue(result.isOfflineMode());
        assertNotNull(result.getWarningMessage());
        assertTrue(result.getWarningMessage().toLowerCase().contains("offline mode"));
        ExtractedLineItem item = result.getItems().get(0);
        assertNull(item.getVendorName());
        assertNull(item.getExpenseDate());
        assertNull(item.getAmountInclGst());
    }
}
