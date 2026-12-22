package com.meridian.auditor.repository;

import com.meridian.auditor.entity.DynamicRule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DynamicRuleRepository extends JpaRepository<DynamicRule, Long> {
    List<DynamicRule> findByEnabledTrueOrderByIdAsc();
}
