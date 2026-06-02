
package com.eventledger.account;

import com.eventledger.account.dto.*;
import com.eventledger.account.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class AccountServiceApplicationTests {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private AccountRepository accountRepository;

	@Autowired
	private TransactionRepository transactionRepository;

	@BeforeEach
	void cleanup() {
		transactionRepository.deleteAll();
		accountRepository.deleteAll();
	}

	@Test
	void applyTransaction_CreatesAccountAndAppliesCredit() throws Exception {
		// Arrange
		String accountId = "acct-" + UUID.randomUUID();
		String eventId = UUID.randomUUID().toString();

		TransactionRequest request = TransactionRequest.builder()
				.eventId(eventId)
				.type("CREDIT")
				.amount(new BigDecimal("100.00"))
				.currency("USD")
				.eventTimestamp(Instant.now())
				.build();

		// Act
		mockMvc.perform(post("/accounts/{accountId}/transactions", accountId)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(request)))
				.andExpect(status().isOk());

		// Assert - Check balance
		MvcResult result = mockMvc.perform(get("/accounts/{accountId}/balance", accountId))
				.andExpect(status().isOk())
				.andReturn();

		BalanceResponse balance = objectMapper.readValue(
				result.getResponse().getContentAsString(), BalanceResponse.class);

		assertThat(balance.getBalance()).isEqualByComparingTo("100.00");
	}

	@Test
	void applyTransaction_BalanceCalculation_CreditAndDebit() throws Exception {
		// Arrange
		String accountId = "acct-" + UUID.randomUUID();

		// Credit 100
		applyTransaction(accountId, "CREDIT", new BigDecimal("100.00"));
		// Credit 50
		applyTransaction(accountId, "CREDIT", new BigDecimal("50.00"));
		// Debit 30
		applyTransaction(accountId, "DEBIT", new BigDecimal("30.00"));

		// Assert - Balance should be 120 (100 + 50 - 30)
		MvcResult result = mockMvc.perform(get("/accounts/{accountId}/balance", accountId))
				.andExpect(status().isOk())
				.andReturn();

		BalanceResponse balance = objectMapper.readValue(
				result.getResponse().getContentAsString(), BalanceResponse.class);

		assertThat(balance.getBalance()).isEqualByComparingTo("120.00");
	}

	@Test
	void applyTransaction_OutOfOrder_CorrectBalance() throws Exception {
		// Arrange
		String accountId = "acct-" + UUID.randomUUID();
		Instant baseTime = Instant.parse("2026-06-01T10:00:00Z");

		// Submit events out of chronological order
		// Event at T+2 minutes (arrives first)
		TransactionRequest tx3 = TransactionRequest.builder()
				.eventId(UUID.randomUUID().toString())
				.type("CREDIT")
				.amount(new BigDecimal("30.00"))
				.currency("USD")
				.eventTimestamp(baseTime.plusSeconds(120))
				.build();

		mockMvc.perform(post("/accounts/{accountId}/transactions", accountId)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(tx3)))
				.andExpect(status().isOk());

		// Event at T+0 (arrives second)
		TransactionRequest tx1 = TransactionRequest.builder()
				.eventId(UUID.randomUUID().toString())
				.type("CREDIT")
				.amount(new BigDecimal("100.00"))
				.currency("USD")
				.eventTimestamp(baseTime)
				.build();

		mockMvc.perform(post("/accounts/{accountId}/transactions", accountId)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(tx1)))
				.andExpect(status().isOk());

		// Event at T+1 (arrives third)
		TransactionRequest tx2 = TransactionRequest.builder()
				.eventId(UUID.randomUUID().toString())
				.type("DEBIT")
				.amount(new BigDecimal("20.00"))
				.currency("USD")
				.eventTimestamp(baseTime.plusSeconds(60))
				.build();

		mockMvc.perform(post("/accounts/{accountId}/transactions", accountId)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(tx2)))
				.andExpect(status().isOk());

		// Assert - Balance should be correct regardless of arrival order
		// 100 (credit) - 20 (debit) + 30 (credit) = 110
		MvcResult result = mockMvc.perform(get("/accounts/{accountId}/balance", accountId))
				.andExpect(status().isOk())
				.andReturn();

		BalanceResponse balance = objectMapper.readValue(
				result.getResponse().getContentAsString(), BalanceResponse.class);

		assertThat(balance.getBalance()).isEqualByComparingTo("110.00");
	}

	@Test
	void applyTransaction_Idempotency_IgnoresDuplicate() throws Exception {
		// Arrange
		String accountId = "acct-" + UUID.randomUUID();
		String eventId = UUID.randomUUID().toString();

		TransactionRequest request = TransactionRequest.builder()
				.eventId(eventId)
				.type("CREDIT")
				.amount(new BigDecimal("100.00"))
				.currency("USD")
				.eventTimestamp(Instant.now())
				.build();

		String requestJson = objectMapper.writeValueAsString(request);

		// Act - Submit twice
		mockMvc.perform(post("/accounts/{accountId}/transactions", accountId)
						.contentType(MediaType.APPLICATION_JSON)
						.content(requestJson))
				.andExpect(status().isOk());

		mockMvc.perform(post("/accounts/{accountId}/transactions", accountId)
						.contentType(MediaType.APPLICATION_JSON)
						.content(requestJson))
				.andExpect(status().isOk());

		// Assert - Balance should only reflect one transaction
		MvcResult result = mockMvc.perform(get("/accounts/{accountId}/balance", accountId))
				.andExpect(status().isOk())
				.andReturn();

		BalanceResponse balance = objectMapper.readValue(
				result.getResponse().getContentAsString(), BalanceResponse.class);

		assertThat(balance.getBalance()).isEqualByComparingTo("100.00");
	}

	@Test
	void getAccount_ReturnsDetailsWithRecentTransactions() throws Exception {
		// Arrange
		String accountId = "acct-" + UUID.randomUUID();

		for (int i = 0; i < 5; i++) {
			applyTransaction(accountId, "CREDIT", new BigDecimal("10.00"));
		}

		// Act
		MvcResult result = mockMvc.perform(get("/accounts/{accountId}", accountId))
				.andExpect(status().isOk())
				.andReturn();

		AccountResponse account = objectMapper.readValue(
				result.getResponse().getContentAsString(), AccountResponse.class);

		// Assert
		assertThat(account.getAccountId()).isEqualTo(accountId);
		assertThat(account.getBalance()).isEqualByComparingTo("50.00");
		assertThat(account.getRecentTransactions()).hasSize(5);
	}

	@Test
	void getBalance_AccountNotFound() throws Exception {
		mockMvc.perform(get("/accounts/nonexistent/balance"))
				.andExpect(status().isNotFound());
	}

	@Test
	void healthEndpoint_ReturnsStatus() throws Exception {
		mockMvc.perform(get("/health"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.service").value("account-service"))
				.andExpect(jsonPath("$.status").value("UP"))
				.andExpect(jsonPath("$.components.database.status").value("UP"));
	}

	@Test
	void traceIdInLogs_AcceptsUpstreamTraceId() throws Exception {
		// Arrange
		String accountId = "acct-" + UUID.randomUUID();
		String traceId = "test-trace-12345";

		TransactionRequest request = TransactionRequest.builder()
				.eventId(UUID.randomUUID().toString())
				.type("CREDIT")
				.amount(new BigDecimal("100.00"))
				.currency("USD")
				.eventTimestamp(Instant.now())
				.build();

		// Act
		mockMvc.perform(post("/accounts/{accountId}/transactions", accountId)
						.header("X-Trace-Id", traceId)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(request)))
				.andExpect(status().isOk())
				.andExpect(header().string("X-Trace-Id", traceId));
	}

	@Test
	void applyTransaction_ValidationFailure() throws Exception {
		String accountId = "acct-" + UUID.randomUUID();

		TransactionRequest request = TransactionRequest.builder()
				.eventId("")
				.type("INVALID")
				.amount(new BigDecimal("-10"))
				.build();

		mockMvc.perform(post("/accounts/{accountId}/transactions", accountId)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(request)))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.details").isArray());
	}

	private void applyTransaction(String accountId, String type, BigDecimal amount) throws Exception {
		TransactionRequest request = TransactionRequest.builder()
				.eventId(UUID.randomUUID().toString())
				.type(type)
				.amount(amount)
				.currency("USD")
				.eventTimestamp(Instant.now())
				.build();

		mockMvc.perform(post("/accounts/{accountId}/transactions", accountId)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(request)))
				.andExpect(status().isOk());
	}
}
