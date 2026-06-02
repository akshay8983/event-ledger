// src/main/java/com/eventledger/account/service/AccountService.java
package com.eventledger.account.service;

import com.eventledger.account.domain.*;
import com.eventledger.account.dto.*;
import com.eventledger.account.exception.*;
import com.eventledger.account.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class AccountService {

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;

    // Custom metrics
    private final AtomicLong transactionsApplied = new AtomicLong(0);
    private final AtomicLong duplicateTransactions = new AtomicLong(0);

    @Transactional
    public void applyTransaction(String accountId, TransactionRequest request) {
        String traceId = MDC.get("traceId");
        log.info("Applying transaction: accountId={}, eventId={}, type={}, amount={}, traceId={}",
                accountId, request.getEventId(), request.getType(), request.getAmount(), traceId);

        // Check for duplicate transaction (idempotency)
        if (transactionRepository.existsByEventId(request.getEventId())) {
            log.info("Duplicate transaction ignored: eventId={}", request.getEventId());
            duplicateTransactions.incrementAndGet();
            return; // Silently ignore duplicates
        }

        // Get or create account
        Account account = accountRepository.findById(accountId)
                .orElseGet(() -> createAccount(accountId, request.getCurrency()));

        // Create transaction record
        Transaction transaction = Transaction.builder()
                .eventId(request.getEventId())
                .accountId(accountId)
                .type(TransactionType.valueOf(request.getType()))
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .eventTimestamp(request.getEventTimestamp())
                .build();

        transactionRepository.save(transaction);

        // Recalculate balance (handles out-of-order events correctly)
        BigDecimal newBalance = transactionRepository.calculateBalance(accountId);
        account.setBalance(newBalance);
        accountRepository.save(account);

        transactionsApplied.incrementAndGet();

        log.info("Transaction applied: eventId={}, newBalance={}", request.getEventId(), newBalance);
    }

    @Transactional(readOnly = true)
    public BalanceResponse getBalance(String accountId) {
        String traceId = MDC.get("traceId");
        log.info("Getting balance: accountId={}, traceId={}", accountId, traceId);

        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new AccountNotFoundException(accountId));

        return BalanceResponse.builder()
                .accountId(account.getAccountId())
                .balance(account.getBalance())
                .currency(account.getCurrency())
                .build();
    }

    @Transactional(readOnly = true)
    public AccountResponse getAccount(String accountId) {
        String traceId = MDC.get("traceId");
        log.info("Getting account details: accountId={}, traceId={}", accountId, traceId);

        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new AccountNotFoundException(accountId));

        List<Transaction> recentTx = transactionRepository
                .findTop10ByAccountIdOrderByEventTimestampDesc(accountId);

        List<TransactionResponse> txResponses = recentTx.stream()
                .map(this::toTransactionResponse)
                .collect(Collectors.toList());

        return AccountResponse.builder()
                .accountId(account.getAccountId())
                .balance(account.getBalance())
                .currency(account.getCurrency())
                .createdAt(account.getCreatedAt())
                .updatedAt(account.getUpdatedAt())
                .recentTransactions(txResponses)
                .build();
    }

    public long getTransactionsApplied() {
        return transactionsApplied.get();
    }

    public long getDuplicateTransactions() {
        return duplicateTransactions.get();
    }

    private Account createAccount(String accountId, String currency) {
        log.info("Creating new account: accountId={}", accountId);
        return Account.builder()
                .accountId(accountId)
                .balance(BigDecimal.ZERO)
                .currency(currency)
                .build();
    }

    private TransactionResponse toTransactionResponse(Transaction tx) {
        return TransactionResponse.builder()
                .eventId(tx.getEventId())
                .type(tx.getType().name())
                .amount(tx.getAmount())
                .currency(tx.getCurrency())
                .eventTimestamp(tx.getEventTimestamp())
                .appliedAt(tx.getAppliedAt())
                .build();
    }
}
