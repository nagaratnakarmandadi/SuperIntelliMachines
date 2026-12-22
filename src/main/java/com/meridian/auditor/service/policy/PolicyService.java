package com.meridian.auditor.service.policy;

import com.meridian.auditor.entity.CityTier;
import com.meridian.auditor.entity.DynamicRule;
import com.meridian.auditor.entity.PolicySettings;
import com.meridian.auditor.repository.DynamicRuleRepository;
import com.meridian.auditor.repository.PolicySettingsRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;

@Service
public class PolicyService {

    private final PolicySettingsRepository settingsRepository;
    private final DynamicRuleRepository ruleRepository;

    public PolicyService(PolicySettingsRepository settingsRepository, DynamicRuleRepository ruleRepository) {
        this.settingsRepository = settingsRepository;
        this.ruleRepository = ruleRepository;
    }

    @Transactional
    public PolicySettings getSettings() {
        return settingsRepository.findById(1L).orElseGet(() -> settingsRepository.save(new PolicySettings()));
    }

    @Transactional
    public PolicySettings saveSettings(PolicySettings updated) {
        updated.setId(1L);
        return settingsRepository.save(updated);
    }

    public List<DynamicRule> getAllRules() {
        return ruleRepository.findAll();
    }

    public List<DynamicRule> getEnabledRules() {
        return ruleRepository.findByEnabledTrueOrderByIdAsc();
    }

    @Transactional
    public DynamicRule saveRule(DynamicRule rule) {
        return ruleRepository.save(rule);
    }

    @Transactional
    public void toggleRule(Long id) {
        ruleRepository.findById(id).ifPresent(rule -> {
            rule.setEnabled(!rule.isEnabled());
            ruleRepository.save(rule);
        });
    }

    @Transactional
    public void deleteRule(Long id) {
        ruleRepository.deleteById(id);
    }

    public CityTier resolveCityTier(String city, PolicySettings settings) {
        if (city == null || city.isBlank()) {
            return CityTier.TIER_3;
        }
        String normalized = city.trim().toLowerCase();
        if (matchesCityList(normalized, settings.getTier1Cities())) {
            return CityTier.TIER_1;
        }
        if (matchesCityList(normalized, settings.getTier2Cities())) {
            return CityTier.TIER_2;
        }
        return CityTier.TIER_3;
    }

    private boolean matchesCityList(String normalizedCity, String csv) {
        if (csv == null || csv.isBlank()) {
            return false;
        }
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .map(String::toLowerCase)
                .filter(s -> !s.isEmpty())
                .anyMatch(c -> c.equals(normalizedCity) || normalizedCity.contains(c));
    }
}
