package com.meridian.auditor;

import com.meridian.auditor.entity.AuditOutcome;
import com.meridian.auditor.entity.ClaimStatus;
import com.meridian.auditor.entity.ExpenseClaim;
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

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "groq.api.key=test-invalid-groq-key",
        "groq.model=qwen/qwen3.8-27b",
        "groq.api.url=http://127.0.0.1:1/unreachable"
})
class GroqFailureClaimPageTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ExpenseClaimRepository claimRepository;

    @Test
    void whenGroqFails_navbarShowsGroqModelAndClaimPageShowsOfflineModeAndNeedsInfo() throws Exception {
        MockMultipartFile receipt = new MockMultipartFile(
                "files",
                "receipt.png",
                "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A}
        );

        MvcResult res = mockMvc.perform(multipart("/claims/upload")
                        .file(receipt)
                        .param("employeeId", "EMP-GROQ-1")
                        .param("employeeName", "Groq Tester")
                        .param("city", "Hyderabad")
                        .param("businessPurpose", "Vendor Audit")
                        .param("submissionDate", "2026-12-22"))
                .andExpect(status().is3xxRedirection())
                .andReturn();

        String redirectUrl = res.getResponse().getRedirectedUrl();
        assertNotNull(redirectUrl);

        mockMvc.perform(get(redirectUrl))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Groq Vision: qwen/qwen3.8-27b")))
                .andExpect(content().string(containsString("offline mode")))
                .andExpect(content().string(containsString("Needs info")));

        ExpenseClaim saved = claimRepository.findAllWithLineItems().stream()
                .filter(c -> "EMP-GROQ-1".equals(c.getEmployeeId()))
                .findFirst()
                .orElseThrow();
        assertTrue(saved.isOfflineFallback());
        assertEquals(ClaimStatus.NEEDS_INFO, saved.getStatus());
        assertEquals(AuditOutcome.NEEDS_INFO, saved.getLineItems().get(0).getAuditOutcome());
    }
}
