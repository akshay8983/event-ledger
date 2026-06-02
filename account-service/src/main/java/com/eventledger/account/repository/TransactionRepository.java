package com.eventledger.account.repository;

import com.eventledger.account.domain.Transaction;
import com.eventledger.account.domain.TransactionType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.util.List;

@Repository
public interface TransactionRepository extends JpaRepository<Transaction, String> {

    List<Transaction> findByAccountIdOrderByEventTimestampDesc(String accountId);

    List<Transaction> findTop10ByAccountIdOrderByEventTimestampDesc(String accountId);

    boolean existsByEventId(String eventId);

    @Query("SELECT COALESCE(SUM(CASE WHEN t.type = 'CREDIT' THEN t.amount ELSE -t.amount END), 0) " +
            "FROM Transaction t WHERE t.accountId = :accountId")
    BigDecimal calculateBalance(String accountId);
}
