// src/main/java/com/eventledger/gateway/client/AccountServiceClient.java
package com.eventledger.gateway.client;

import com.eventledger.gateway.dto.BalanceResponse;
import com.eventledger.gateway.dto.TransactionRequest;
import com.eventledger.gateway.exception.AccountServiceException;
import com.eventledger.gateway.exception.AccountServiceUnavailableException;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.resilience4j.timelimiter.annotation.TimeLimiter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;
import java.util.concurrent.CompletableFuture;

@Component
@RequiredArgsConstructor
@Slf4j
public class AccountServiceClient {

    private final RestTemplate accountServiceRestTemplate;

    private static final Logger log =
            LoggerFactory.getLogger(AccountServiceClient.class);

    @CircuitBreaker(name = "accountService", fallbackMethod = "applyTransactionFallback")
    @Retry(name = "accountService")
    public void applyTransaction(String accountId, TransactionRequest request) {
        String traceId = MDC.get("traceId");
        log.info("Applying transaction to account: {}, eventId: {}, traceId: {}",
                accountId, request.getEventId(), traceId);

        try {
            ResponseEntity<Void> response = accountServiceRestTemplate.postForEntity(
                    "/accounts/{accountId}/transactions",
                    request,
                    Void.class,
                    accountId
            );

            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new AccountServiceException("Failed to apply transaction: " + response.getStatusCode());
            }

            log.info("Transaction applied successfully for eventId: {}", request.getEventId());

        } catch (ResourceAccessException e) {
            log.error("Account service unavailable: {}", e.getMessage());
            throw new AccountServiceUnavailableException("Account service is unavailable", e);
        } catch (HttpClientErrorException e) {
            log.error("Client error from account service: {}", e.getMessage());
            throw new AccountServiceException("Client error: " + e.getMessage(), e);
        } catch (HttpServerErrorException e) {
            log.error("Server error from account service: {}", e.getMessage());
            throw new AccountServiceUnavailableException("Account service error", e);
        }
    }

    public void applyTransactionFallback(String accountId, TransactionRequest request, Throwable t) {
        log.warn("Circuit breaker fallback triggered for account: {}, eventId: {}, reason: {}",
                accountId, request.getEventId(), t.getMessage());
        throw new AccountServiceUnavailableException(
                "Account service is currently unavailable. Please try again later.", t);
    }

    @CircuitBreaker(name = "accountService", fallbackMethod = "getBalanceFallback")
    @Retry(name = "accountService")
    public BalanceResponse getBalance(String accountId) {
        String traceId = MDC.get("traceId");
        log.info("Fetching balance for account: {}, traceId: {}", accountId, traceId);

        try {
            ResponseEntity<BalanceResponse> response = accountServiceRestTemplate.getForEntity(
                    "/accounts/{accountId}/balance",
                    BalanceResponse.class,
                    accountId
            );

            return response.getBody();

        } catch (ResourceAccessException e) {
            log.error("Account service unavailable while fetching balance: {}", e.getMessage());
            throw new AccountServiceUnavailableException("Account service is unavailable", e);
        }
    }

    public BalanceResponse getBalanceFallback(String accountId, Throwable t) {
        log.warn("Circuit breaker fallback triggered for balance query, account: {}, reason: {}",
                accountId, t.getMessage());
        throw new AccountServiceUnavailableException(
                "Account service is currently unavailable. Balance cannot be retrieved.", t);
    }

    public boolean isHealthy() {
        try {
            ResponseEntity<String> response = accountServiceRestTemplate.getForEntity(
                    "/health", String.class);
            return response.getStatusCode().is2xxSuccessful();
        } catch (Exception e) {
            log.warn("Account service health check failed: {}", e.getMessage());
            return false;
        }
    }
}
