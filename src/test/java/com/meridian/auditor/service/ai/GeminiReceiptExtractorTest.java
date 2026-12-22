package com.meridian.auditor.service.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.meridian.auditor.dto.ExtractedReceiptData;
import com.meridian.auditor.dto.ExtractedReceiptData.ExtractedLineItem;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class GeminiReceiptExtractorTest {

    @Test
    void whenGeminiFails_returnsOfflineModeWarningAndLeavesFieldsNullWithoutSampleValues() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://example.test/v1beta/models");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        GeminiReceiptExtractor extractor = new GeminiReceiptExtractor(
                builder.build(),
                new ObjectMapper(),
                "test-api-key",
                "gemini-3.8-flash"
        );

        server.expect(requestTo("https://example.test/v1beta/models/gemini-3.8-flash:generateContent?key=test-api-key"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        // Even with a sample_* filename, a live Gemini failure must NOT inject sample or guessed values
        ExtractedReceiptData result = extractor.extract(
                new byte[]{1, 2, 3, 4},
                "image/png",
                "sample_01_hotel_split.png",
                "Hotel receipt"
        );

        server.verify();
        assertTrue(result.isOfflineMode());
        assertNotNull(result.getWarningMessage());
        assertTrue(result.getWarningMessage().toLowerCase().contains("offline mode"));

        assertEquals(1, result.getItems().size());
        ExtractedLineItem item = result.getItems().get(0);
        assertNull(item.getVendorName());
        assertNull(item.getExpenseDate());
        assertNull(item.getAmountInclGst());
        assertNull(item.getAmountExclGst());
        assertTrue(item.getUnreadableFields().contains("expenseDate"));
        assertTrue(item.getUnreadableFields().contains("amountInclGst"));
    }

    @Test
    void whenApiKeyMissing_normalUploadNeverReturnsHardcodedSampleValues() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://example.test/v1beta/models");
        GeminiReceiptExtractor extractor = new GeminiReceiptExtractor(
                builder.build(),
                new ObjectMapper(),
                "",
                "gemini-3.8-flash"
        );

        ExtractedReceiptData result = extractor.extract(
                new byte[]{1, 2, 3, 4},
                "image/png",
                "sample_01_hotel_split.png",
                "Hotel receipt"
        );

        assertTrue(result.isOfflineMode());
        assertNotNull(result.getWarningMessage());
        assertTrue(result.getWarningMessage().toLowerCase().contains("offline mode"));
        assertEquals(1, result.getItems().size());
        ExtractedLineItem item = result.getItems().get(0);
        assertNull(item.getVendorName());
        assertNull(item.getExpenseDate());
        assertNull(item.getAmountInclGst());
    }
}
