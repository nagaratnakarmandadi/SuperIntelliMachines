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
import java.util.Map;

@Service
public class PolicyService {

    private static final Map<String, String> CITY_ALIASES = Map.ofEntries(
            Map.entry("bengaluru", "bengaluru"),
            Map.entry("bangalore", "bengaluru"),
            Map.entry("bengular", "bengaluru"),
            Map.entry("benguluru", "bengaluru"),
            Map.entry("bengalore", "bengaluru"),
            Map.entry("bangaluru", "bengaluru"),
            Map.entry("blr", "bengaluru"),
            Map.entry("hyderabad", "hyderabad"),
            Map.entry("hyderbad", "hyderabad"),
            Map.entry("hydrabad", "hyderabad"),
            Map.entry("secunderabad", "hyderabad"),
            Map.entry("cyberabad", "hyderabad"),
            Map.entry("hyd", "hyderabad"),
            Map.entry("mumbai", "mumbai"),
            Map.entry("bombay", "mumbai"),
            Map.entry("navi mumbai", "mumbai"),
            Map.entry("thane", "mumbai"),
            Map.entry("bom", "mumbai"),
            Map.entry("delhi", "delhi ncr"),
            Map.entry("new delhi", "delhi ncr"),
            Map.entry("delhi ncr", "delhi ncr"),
            Map.entry("ncr", "delhi ncr"),
            Map.entry("gurgaon", "delhi ncr"),
            Map.entry("gurugram", "delhi ncr"),
            Map.entry("noida", "delhi ncr"),
            Map.entry("greater noida", "delhi ncr"),
            Map.entry("faridabad", "delhi ncr"),
            Map.entry("ghaziabad", "delhi ncr"),
            Map.entry("chennai", "chennai"),
            Map.entry("madras", "chennai"),
            Map.entry("kolkata", "kolkata"),
            Map.entry("calcutta", "kolkata"),
            Map.entry("pune", "pune"),
            Map.entry("poona", "pune"),
            Map.entry("ahmedabad", "ahmedabad"),
            Map.entry("amdavad", "ahmedabad"),
            Map.entry("visakhapatnam", "visakhapatnam"),
            Map.entry("vishakhapatnam", "visakhapatnam"),
            Map.entry("vizag", "visakhapatnam"),
            Map.entry("kochi", "kochi"),
            Map.entry("cochin", "kochi"),
            Map.entry("ernakulam", "kochi")
    );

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
        String canonical = canonicalCityName(city);
        if (matchesCityList(canonical, settings.getTier1Cities())) {
            return CityTier.TIER_1;
        }
        if (matchesCityList(canonical, settings.getTier2Cities())) {
            return CityTier.TIER_2;
        }
        return CityTier.TIER_3;
    }

    public boolean citiesMatch(String claimCity, String receiptCity) {
        if (claimCity == null || claimCity.isBlank() || receiptCity == null || receiptCity.isBlank()) {
            return true;
        }
        String c1 = canonicalCityName(claimCity);
        String c2 = canonicalCityName(receiptCity);
        if (c1.isBlank() || c2.isBlank()) {
            return true;
        }
        return c1.equals(c2) || c1.contains(c2) || c2.contains(c1) || editDistance(c1, c2) <= 2;
    }

    public String canonicalCityName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String cleaned = raw.toLowerCase()
                .replaceAll("\\d+", " ")
                .replaceAll("[^a-z\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.isEmpty()) {
            return "";
        }
        if (CITY_ALIASES.containsKey(cleaned)) {
            return CITY_ALIASES.get(cleaned);
        }
        // Check aliases against individual words or adjacent pairs (handles "gachibowli hyderabad telangana")
        String[] tokens = cleaned.split(" ");
        for (int i = 0; i < tokens.length; i++) {
            if (i + 1 < tokens.length) {
                String pair = tokens[i] + " " + tokens[i + 1];
                if (CITY_ALIASES.containsKey(pair)) {
                    return CITY_ALIASES.get(pair);
                }
            }
            if (CITY_ALIASES.containsKey(tokens[i])) {
                return CITY_ALIASES.get(tokens[i]);
            }
        }
        for (String token : tokens) {
            if (token.length() >= 5) {
                for (Map.Entry<String, String> entry : CITY_ALIASES.entrySet()) {
                    if (editDistance(token, entry.getKey()) <= 2) {
                        return entry.getValue();
                    }
                }
            }
        }
        return cleaned;
    }

    private boolean matchesCityList(String canonicalCity, String csv) {
        if (csv == null || csv.isBlank() || canonicalCity.isBlank()) {
            return false;
        }
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .map(String::toLowerCase)
                .filter(s -> !s.isEmpty())
                .anyMatch(c -> {
                    String canonEntry = CITY_ALIASES.getOrDefault(c, c);
                    return canonEntry.equals(canonicalCity)
                            || canonicalCity.contains(canonEntry)
                            || (canonicalCity.length() >= 5 && editDistance(canonicalCity, canonEntry) <= 2);
                });
    }

    private static int editDistance(String a, String b) {
        int[][] dp = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) dp[i][0] = i;
        for (int j = 0; j <= b.length(); j++) dp[0][j] = j;
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int cost = (a.charAt(i - 1) == b.charAt(j - 1)) ? 0 : 1;
                dp[i][j] = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost);
            }
        }
        return dp[a.length()][b.length()];
    }
}
