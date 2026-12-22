package com.meridian.auditor.repository;

import com.meridian.auditor.entity.PolicySettings;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface PolicySettingsRepository extends JpaRepository<PolicySettings, Long> {
}
