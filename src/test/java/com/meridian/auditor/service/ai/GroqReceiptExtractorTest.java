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

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GroqReceiptExtractorTest {

    @Test
    void whenGroqReturnsQwenThinkAndJson_extractsLineItemsCleanly() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://groq.test/openai/v1/chat/completions");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        GroqReceiptExtractor extractor = new GroqReceiptExtractor(
                builder.build(),
                new ObjectMapper(),
                "test-groq-key",
                "qwen/qwen3.8-27b"
        );

        String groqResponse = """
                {
                  "choices": [
                    {
                      "message": {
                        "content": "<think>Reading receipt...</think>{\\"detectedLanguage\\":\\"Hindi\\",\\"translatedNote\\":\\"Lunch\\",\\"items\\":[{\\"vendorName\\":\\"Annapurna Dhaba\\",\\"billNumber\\":\\"AD-10\\",\\"expenseDate\\":\\"2026-12-18\\",\\"category\\":\\"MEALS\\",\\"description\\":\\"Thali Lunch\\",\\"amountExclGst\\":400,\\"gstAmount\\":20,\\"amountInclGst\\":420,\\"amountInFigures\\":420,\\"unreadableFields\\":[]}]}"
                      }
                    }
                  ]
                }
                """;

        server.expect(requestTo("https://groq.test/openai/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-groq-key"))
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
    void whenGroqFails_returnsOfflineModeWarningAndNullAmountsWithoutGuessing() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://groq.test/openai/v1/chat/completions");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        GroqReceiptExtractor extractor = new GroqReceiptExtractor(
                builder.build(),
                new ObjectMapper(),
                "test-groq-key",
                "qwen/qwen3.8-27b"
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
