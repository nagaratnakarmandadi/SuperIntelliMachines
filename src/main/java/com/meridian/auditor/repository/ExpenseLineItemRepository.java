package com.meridian.auditor.repository;

import com.meridian.auditor.entity.ExpenseLineItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ExpenseLineItemRepository extends JpaRepository<ExpenseLineItem, Long> {

    @Query("SELECT l FROM ExpenseLineItem l JOIN FETCH l.claim c LEFT JOIN FETCH l.receiptFile r ORDER BY c.id ASC, l.id ASC")
    List<ExpenseLineItem> findAllWithClaimAndReceipt();
}
