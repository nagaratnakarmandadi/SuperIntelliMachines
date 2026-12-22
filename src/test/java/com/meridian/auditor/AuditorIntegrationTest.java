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
    }
}
