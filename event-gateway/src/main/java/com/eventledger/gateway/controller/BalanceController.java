// src/main/java/com/eventledger/gateway/controller/BalanceController.java
package com.eventledger.gateway.controller;

import com.eventledger.gateway.dto.BalanceResponse;
import com.eventledger.gateway.service.EventService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/accounts")
@RequiredArgsConstructor
public class BalanceController {

    private final EventService eventService;

    private static final Logger log =
            LoggerFactory.getLogger(BalanceController.class);

    @GetMapping("/{accountId}/balance")
    public ResponseEntity<BalanceResponse> getBalance(@PathVariable String accountId) {
        log.debug("Received balance request for account: {}", accountId);
        BalanceResponse response = eventService.getBalance(accountId);
        return ResponseEntity.ok(response);
    }
}
