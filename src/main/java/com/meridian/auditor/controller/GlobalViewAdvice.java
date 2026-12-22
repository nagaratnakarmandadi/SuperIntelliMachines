package com.meridian.auditor.controller;

import com.meridian.auditor.service.ai.GeminiReceiptExtractor;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice
public class GlobalViewAdvice {

    private final GeminiReceiptExtractor extractor;

    public GlobalViewAdvice(GeminiReceiptExtractor extractor) {
        this.extractor = extractor;
    }

    @ModelAttribute("geminiConfigured")
    public boolean geminiConfigured() {
        return extractor.isGeminiConfigured();
    }
}
