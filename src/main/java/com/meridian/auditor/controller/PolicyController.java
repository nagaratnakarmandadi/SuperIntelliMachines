package com.meridian.auditor.controller;

import com.meridian.auditor.entity.AuditOutcome;
import com.meridian.auditor.entity.DynamicRule;
import com.meridian.auditor.entity.ExpenseCategory;
import com.meridian.auditor.entity.PolicySettings;
import com.meridian.auditor.service.policy.PolicyAuditEngine;
import com.meridian.auditor.service.policy.PolicyService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/policy")
public class PolicyController {

    private final PolicyService policyService;
    private final PolicyAuditEngine auditEngine;

    public PolicyController(PolicyService policyService, PolicyAuditEngine auditEngine) {
        this.policyService = policyService;
        this.auditEngine = auditEngine;
    }

    @GetMapping
    public String viewPolicy(Model model) {
        model.addAttribute("settings", policyService.getSettings());
        model.addAttribute("rules", policyService.getAllRules());
        model.addAttribute("newRule", new DynamicRule());
        model.addAttribute("categories", ExpenseCategory.values());
        model.addAttribute("outcomes", AuditOutcome.values());
        return "policy";
    }

    @PostMapping("/save")
    public String savePolicy(@ModelAttribute PolicySettings settings, RedirectAttributes redirectAttributes) {
        policyService.saveSettings(settings);
        auditEngine.auditAllClaims();
        redirectAttributes.addFlashAttribute("success", "Policy limits updated and all claims re-audited!");
        return "redirect:/policy";
    }

    @PostMapping("/rules/add")
    public String addRule(@ModelAttribute DynamicRule newRule, RedirectAttributes redirectAttributes) {
        if (newRule.getRuleName() == null || newRule.getRuleName().isBlank()) {
            redirectAttributes.addFlashAttribute("error", "Rule name is required.");
            return "redirect:/policy";
        }
        newRule.setEnabled(true);
        policyService.saveRule(newRule);
        auditEngine.auditAllClaims();
        redirectAttributes.addFlashAttribute("success", "Added custom rule '" + newRule.getRuleName() + "' and re-audited all claims!");
        return "redirect:/policy";
    }

    @PostMapping("/rules/{id}/toggle")
    public String toggleRule(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        policyService.toggleRule(id);
        auditEngine.auditAllClaims();
        redirectAttributes.addFlashAttribute("success", "Toggled custom rule and re-audited all claims.");
        return "redirect:/policy";
    }

    @PostMapping("/rules/{id}/delete")
    public String deleteRule(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        policyService.deleteRule(id);
        auditEngine.auditAllClaims();
        redirectAttributes.addFlashAttribute("success", "Deleted custom rule and re-audited all claims.");
        return "redirect:/policy";
    }
}
