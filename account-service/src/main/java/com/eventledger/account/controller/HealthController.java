package com.eventledger.account.controller;

import com.eventledger.account.dto.HealthResponse;
import com.eventledger.account.service.AccountService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class HealthController {

    private final AccountService accountService;

    @GetMapping("/health")
    public ResponseEntity<HealthResponse> health() {
        return ResponseEntity.ok(HealthResponse.builder()
                .status("UP")
                .service("account-service")
                .components(Map.of(
                        "database", Map.of("status", "UP"),
                        "metrics", Map.of(
                                "transactionsApplied", accountService.getTransactionsApplied(),
                                "duplicateTransactions", accountService.getDuplicateTransactions()
                        )
                ))
                .build());
    }
}
