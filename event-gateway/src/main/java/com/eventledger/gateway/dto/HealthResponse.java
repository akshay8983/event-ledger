// src/main/java/com/eventledger/gateway/dto/HealthResponse.java
package com.eventledger.gateway.dto;

import lombok.*;
import java.util.Map;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class HealthResponse {
    private String status;
    private String service;
    private Map<String, Object> components;
}
