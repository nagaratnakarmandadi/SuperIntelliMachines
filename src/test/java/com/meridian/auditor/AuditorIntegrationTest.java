package com.meridian.auditor;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuditorIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void testDemoPackLoadPolicyUpdateAndExports() throws Exception {
        // Load 12-receipt demo starter pack
        mockMvc.perform(post("/claims/load-demo"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/claims"));

        // Review queue renders demo claims with explicit Demo Data label
        mockMvc.perform(get("/claims"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Demo Data")))
                .andExpect(content().string(containsString("Rahul Sharma")))
                .andExpect(content().string(containsString("Neha Verma")));

        // Add a custom dynamic rule and verify re-audit works
        mockMvc.perform(post("/policy/rules/add")
                .param("ruleName", "Demo Cap Check")
                .param("targetCategory", "LOCAL_TRAVEL")
                .param("targetField", "amountInclGst")
                .param("operator", "GT")
                .param("thresholdValue", "500")
                .param("outcome", "NEEDS_INFO")
                .param("reasonMessage", "Needs ride justification"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/policy"));

        // CSV Export
        mockMvc.perform(get("/reports/export/csv"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("text/csv")))
                .andExpect(content().string(containsString("EMPLOYEE SUMMARY")))
                .andExpect(content().string(containsString("Rahul Sharma")));

        // PDF Export
        mockMvc.perform(get("/reports/export/pdf"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf"));

        // Uploading without typing a city or employeeName is allowed (auto-detected from bill when available)
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/claims/upload")
                        .file(new org.springframework.mock.web.MockMultipartFile(
                                "files", "hotel.png", "image/png", new byte[]{1, 2, 3, 4}))
                        .param("employeeId", "EMP-NOCITY")
                        .param("submissionDate", "2026-12-22"))
                .andExpect(status().is3xxRedirection());

        // Live preview endpoint returns JSON (offline mode in test profile with no API key)
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/claims/api/extract-preview")
                        .file(new org.springframework.mock.web.MockMultipartFile(
                                "files", "fresh.png", "image/png", new byte[]{9, 8, 7, 6})))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"offlineMode\":true")));

        // Reports page shows both Policy Eligible and Finance Approved columns
        mockMvc.perform(get("/reports"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Policy Eligible")))
                .andExpect(content().string(containsString("Finance Approved")));

        // Guardrail: Claim #1 in demo pack contains NEEDS_INFO line items -> cannot be marked APPROVED
        mockMvc.perform(post("/claims/1/decide")
                        .param("decision", "APPROVED")
                        .param("reviewerNote", "Attempt premature approve"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", containsString("Cannot approve Claim #1")));

        // Uploading an already submitted duplicate receipt bytes MUST NOT add a new claim and MUST show error
        byte[] dupBytes = "duplicate-receipt-bytes-check".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/claims/upload")
                        .file(new org.springframework.mock.web.MockMultipartFile(
                                "files", "first.png", "image/png", dupBytes))
                        .param("employeeId", "EMP-DUP1")
                        .param("submissionDate", "2026-12-22"))
                .andExpect(status().is3xxRedirection());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/claims/upload")
                        .file(new org.springframework.mock.web.MockMultipartFile(
                                "files", "second.png", "image/png", dupBytes))
                        .param("employeeId", "EMP-DUP1")
                        .param("submissionDate", "2026-12-22"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/claims/new"))
                .andExpect(flash().attribute("error", containsString("Duplicate bill rejected")));

        // Live preview also flags duplicate immediately before submit
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/claims/api/extract-preview")
                        .file(new org.springframework.mock.web.MockMultipartFile(
                                "files", "second.png", "image/png", dupBytes)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"duplicateDetected\":true")))
                .andExpect(content().string(containsString("Duplicate bill rejected")));
    }
}
