// src/main/java/com/eventledger/gateway/controller/HealthController.java
package com.eventledger.gateway.controller;

import com.eventledger.gateway.client.AccountServiceClient;
import com.eventledger.gateway.dto.HealthResponse;
import com.eventledger.gateway.service.EventService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class HealthController {

    private final AccountServiceClient accountServiceClient;
    private final EventService eventService;
    private final CircuitBreakerRegistry circuitBreakerRegistry;

    private static final Logger log =
            LoggerFactory.getLogger(HealthController.class);

    @GetMapping("/health")
    public ResponseEntity<HealthResponse> health() {
        Map<String, Object> components = new HashMap<>();

        // Database status
        components.put("database", Map.of("status", "UP"));

        // Account service status
        boolean accountServiceHealthy = accountServiceClient.isHealthy();
        components.put("accountService", Map.of(
                "status", accountServiceHealthy ? "UP" : "DOWN"
        ));

        // Circuit breaker status
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("accountService");
        components.put("circuitBreaker", Map.of(
                "state", cb.getState().name(),
                "failureRate", cb.getMetrics().getFailureRate(),
                "bufferedCalls", cb.getMetrics().getNumberOfBufferedCalls()
        ));

        // Custom metrics
        components.put("metrics", eventService.getMetrics());

        String overallStatus = accountServiceHealthy ? "UP" : "DEGRADED";

        return ResponseEntity.ok(HealthResponse.builder()
                .status(overallStatus)
                .service("event-gateway")
                .components(components)
                .build());
    }
}
