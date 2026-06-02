package com.eventledger.gateway.dto;

import lombok.*;
import java.math.BigDecimal;
import java.time.Instant;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TransactionRequest {
    private String eventId;
    private String type;
    private BigDecimal amount;
    private String currency;
    private Instant eventTimestamp;
}