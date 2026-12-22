package com.meridian.auditor.repository;

import com.meridian.auditor.entity.ExpenseClaim;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ExpenseClaimRepository extends JpaRepository<ExpenseClaim, Long> {

    @Query("SELECT DISTINCT c FROM ExpenseClaim c LEFT JOIN FETCH c.lineItems l LEFT JOIN FETCH l.receiptFile ORDER BY c.id DESC")
    List<ExpenseClaim> findAllWithLineItems();

    @Query("SELECT DISTINCT c FROM ExpenseClaim c LEFT JOIN FETCH c.lineItems l LEFT JOIN FETCH l.receiptFile WHERE c.claimMonth = :month ORDER BY c.id DESC")
    List<ExpenseClaim> findByClaimMonthWithLineItems(@Param("month") String month);

    @Query("SELECT DISTINCT c FROM ExpenseClaim c LEFT JOIN FETCH c.lineItems l LEFT JOIN FETCH l.receiptFile WHERE c.id = :id")
    Optional<ExpenseClaim> findByIdWithLineItems(@Param("id") Long id);

    @Query("SELECT DISTINCT c FROM ExpenseClaim c LEFT JOIN FETCH c.receipts WHERE c.id = :id")
    Optional<ExpenseClaim> findByIdWithReceipts(@Param("id") Long id);

    @Query("SELECT DISTINCT c.claimMonth FROM ExpenseClaim c ORDER BY c.claimMonth DESC")
    List<String> findDistinctMonths();
}
