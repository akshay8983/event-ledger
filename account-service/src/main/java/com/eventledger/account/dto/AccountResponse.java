package com.eventledger.account.dto;

import lombok.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AccountResponse {
    private String accountId;
    private BigDecimal balance;
    private String currency;
    private Instant createdAt;
    private Instant updatedAt;
    private List<TransactionResponse> recentTransactions;
}
