package com.meridian.auditor;

import com.meridian.auditor.entity.AuditOutcome;
import com.meridian.auditor.entity.ClaimStatus;
import com.meridian.auditor.entity.ExpenseClaim;
import com.meridian.auditor.entity.ExpenseLineItem;
import com.meridian.auditor.repository.ExpenseClaimRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "gemini.api.key=test-invalid-key",
        "gemini.model=gemini-3.8-flash",
        "gemini.api.base-url=http://127.0.0.1:1/unreachable"
})
class GeminiFailureClaimPageTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ExpenseClaimRepository claimRepository;

    @Test
    void whenGeminiExtractionFails_claimPageShowsOfflineModeWarningAndMarksNeedsInfoWithoutGuessedValues() throws Exception {
        MockMultipartFile receipt = new MockMultipartFile(
                "files",
                "sample_01_hotel_split.png",
                "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A}
        );

        MvcResult uploadResult = mockMvc.perform(multipart("/claims/upload")
                        .file(receipt)
                        .param("employeeId", "EMP-999")
                        .param("employeeName", "Anita Test")
                        .param("city", "Mumbai")
                        .param("businessPurpose", "Client Audit")
                        .param("submissionDate", "2026-12-22"))
                .andExpect(status().is3xxRedirection())
                .andReturn();

        String redirectUrl = uploadResult.getResponse().getRedirectedUrl();
        assertNotNull(redirectUrl);
        assertTrue(redirectUrl.startsWith("/claims/"));

        mockMvc.perform(get(redirectUrl))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("offline mode")))
                .andExpect(content().string(containsString("Needs info")))
                .andExpect(content().string(not(containsString("Hotel Deccan Grand"))))
                .andExpect(content().string(not(containsString("11872"))));

        List<ExpenseClaim> claims = claimRepository.findAllWithLineItems();
        ExpenseClaim saved = claims.stream()
                .filter(c -> "EMP-999".equals(c.getEmployeeId()))
                .findFirst()
                .orElseThrow();

        assertTrue(saved.isOfflineFallback());
        assertEquals(ClaimStatus.NEEDS_INFO, saved.getStatus());
        assertEquals(1, saved.getLineItems().size());

        ExpenseLineItem item = saved.getLineItems().get(0);
        assertEquals(AuditOutcome.NEEDS_INFO, item.getAuditOutcome());
        assertNull(item.getVendorName());
        assertNull(item.getExpenseDate());
        assertNull(item.getAmountInclGst());
    }
}
