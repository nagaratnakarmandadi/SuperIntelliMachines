package com.meridian.auditor.controller;

import com.meridian.auditor.service.ai.GeminiReceiptExtractor;
import com.meridian.auditor.service.ai.GroqReceiptExtractor;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice
public class GlobalViewAdvice {

    private final GeminiReceiptExtractor geminiExtractor;
    private final GroqReceiptExtractor groqExtractor;

    public GlobalViewAdvice(GeminiReceiptExtractor geminiExtractor, GroqReceiptExtractor groqExtractor) {
        this.geminiExtractor = geminiExtractor;
        this.groqExtractor = groqExtractor;
    }

    @ModelAttribute("aiConfigured")
    public boolean aiConfigured() {
        return groqExtractor.isConfigured() || geminiExtractor.isGeminiConfigured();
    }

    @ModelAttribute("aiProviderLabel")
    public String aiProviderLabel() {
        if (groqExtractor.isConfigured()) {
            return "Groq Vision: " + groqExtractor.getModel();
        }
        if (geminiExtractor.isGeminiConfigured()) {
            return "Gemini Vision: " + geminiExtractor.getModel();
        }
        return "Offline / Demo Extractor";
    }

    @ModelAttribute("geminiConfigured")
    public boolean geminiConfigured() {
        return aiConfigured();
    }
}
