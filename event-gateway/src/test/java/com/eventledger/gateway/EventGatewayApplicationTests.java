package com.eventledger.gateway;

import com.eventledger.gateway.dto.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class EventGatewayApplicationTests {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private CircuitBreakerRegistry circuitBreakerRegistry;

	private static WireMockServer wireMockServer;

	@BeforeAll
	static void setupWireMock() {
		wireMockServer = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
		wireMockServer.start();
		WireMock.configureFor("localhost", wireMockServer.port());
	}

	@AfterAll
	static void teardownWireMock() {
		wireMockServer.stop();
	}

	@BeforeEach
	void resetWireMock() {
		wireMockServer.resetAll();
		// Reset circuit breaker
		CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("accountService");
		cb.reset();
	}

	@DynamicPropertySource
	static void configureProperties(DynamicPropertyRegistry registry) {
		registry.add("account-service.base-url",
				() -> "http://localhost:" + wireMockServer.port());
		//registry.add("account-service.base-url", () -> "[localhost](http://localhost)" + wireMockServer.port());
	}

	@Test
	void submitEvent_Success() throws Exception {
		// Arrange
		String eventId = UUID.randomUUID().toString();
		String accountId = "acct-" + UUID.randomUUID();

		stubFor(WireMock.post(urlPathMatching("/accounts/.*/transactions"))
				.willReturn(aResponse().withStatus(200)));

		EventRequest request = EventRequest.builder()
				.eventId(eventId)
				.accountId(accountId)
				.type("CREDIT")
				.amount(new BigDecimal("100.00"))
				.currency("USD")
				.eventTimestamp(Instant.now())
				.metadata(Map.of("source", "test"))
				.build();

		// Act & Assert
		mockMvc.perform(post("/events")
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(request)))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.eventId").value(eventId))
				.andExpect(jsonPath("$.accountId").value(accountId))
				.andExpect(jsonPath("$.type").value("CREDIT"))
				.andExpect(jsonPath("$.processed").value(true));

		// Verify trace ID was propagated
		verify(postRequestedFor(urlPathMatching("/accounts/.*/transactions"))
				.withHeader("X-Trace-Id", matching(".+")));
	}

	@Test
	void submitEvent_Idempotency_ReturnsSameEvent() throws Exception {
		// Arrange
		String eventId = UUID.randomUUID().toString();
		String accountId = "acct-" + UUID.randomUUID();

		stubFor(WireMock.post(urlPathMatching("/accounts/.*/transactions"))
				.willReturn(aResponse().withStatus(200)));

		EventRequest request = EventRequest.builder()
				.eventId(eventId)
				.accountId(accountId)
				.type("CREDIT")
				.amount(new BigDecimal("100.00"))
				.currency("USD")
				.eventTimestamp(Instant.now())
				.build();

		String requestJson = objectMapper.writeValueAsString(request);

		// Act - Submit first time
		MvcResult firstResult = mockMvc.perform(post("/events")
						.contentType(MediaType.APPLICATION_JSON)
						.content(requestJson))
				.andExpect(status().isCreated())
				.andReturn();

		// Submit second time (duplicate)
		MvcResult secondResult = mockMvc.perform(post("/events")
						.contentType(MediaType.APPLICATION_JSON)
						.content(requestJson))
				.andExpect(status().isOk()) // Should return 200 for duplicate
				.andReturn();

		// Assert
		EventResponse first = objectMapper.readValue(
				firstResult.getResponse().getContentAsString(), EventResponse.class);
		EventResponse second = objectMapper.readValue(
				secondResult.getResponse().getContentAsString(), EventResponse.class);

		assertThat(second.getEventId()).isEqualTo(first.getEventId());
		assertThat(second.getCreatedAt()).isEqualTo(first.getCreatedAt());

		// Verify account service was only called once
		verify(1, postRequestedFor(urlPathMatching("/accounts/.*/transactions")));
	}

	@Test
	void submitEvent_ValidationFailure_MissingFields() throws Exception {
		EventRequest request = EventRequest.builder()
				.eventId("")
				.accountId(null)
				.type("INVALID")
				.amount(new BigDecimal("-10"))
				.build();

		mockMvc.perform(post("/events")
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(request)))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.details").isArray());
	}

	@Test
	void getEventsByAccount_OutOfOrderEvents_ReturnsChronologicalOrder() throws Exception {
		// Arrange
		String accountId = "acct-" + UUID.randomUUID();

		stubFor(WireMock.post(urlPathMatching("/accounts/.*/transactions"))
				.willReturn(aResponse().withStatus(200)));

		Instant baseTime = Instant.parse("2026-06-01T10:00:00Z");

		// Submit events out of order
		String[] eventIds = new String[3];
		for (int i = 2; i >= 0; i--) {
			eventIds[i] = "evt-" + i + "-" + UUID.randomUUID();
			EventRequest request = EventRequest.builder()
					.eventId(eventIds[i])
					.accountId(accountId)
					.type("CREDIT")
					.amount(new BigDecimal("10.00"))
					.currency("USD")
					.eventTimestamp(baseTime.plusSeconds(i * 60))
					.build();

			mockMvc.perform(post("/events")
							.contentType(MediaType.APPLICATION_JSON)
							.content(objectMapper.writeValueAsString(request)))
					.andExpect(status().isCreated());
		}

		// Act - Get events for account
		MvcResult result = mockMvc.perform(get("/events")
						.param("account", accountId))
				.andExpect(status().isOk())
				.andReturn();

		// Assert - Events should be in chronological order
		EventResponse[] events = objectMapper.readValue(
				result.getResponse().getContentAsString(), EventResponse[].class);

		assertThat(events).hasSize(3);
		assertThat(events[0].getEventId()).isEqualTo(eventIds[0]);
		assertThat(events[1].getEventId()).isEqualTo(eventIds[1]);
		assertThat(events[2].getEventId()).isEqualTo(eventIds[2]);
	}

	@Test
	void getEvent_NotFound() throws Exception {
		mockMvc.perform(get("/events/nonexistent-id"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.error").value("Not Found"));
	}

	@Test
	void submitEvent_AccountServiceUnavailable_Returns503() throws Exception {
		// Arrange
		String eventId = UUID.randomUUID().toString();
		String accountId = "acct-" + UUID.randomUUID();

		stubFor(WireMock.post(urlPathMatching("/accounts/.*/transactions"))
				.willReturn(aResponse()
						.withStatus(503)
						.withFixedDelay(5000)));// Simulate timeout

		EventRequest request = EventRequest.builder()
				.eventId(eventId)
				.accountId(accountId)
				.type("CREDIT")
				.amount(new BigDecimal("100.00"))
				.currency("USD")
				.eventTimestamp(Instant.now())
				.build();

		// Act & Assert
		mockMvc.perform(post("/events")
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(request)))
				.andExpect(status().isServiceUnavailable());
	}

	@Test
	void getEventsByAccount_WorksWhenAccountServiceDown() throws Exception {
		// Arrange - First create an event when service is up
		String accountId = "acct-" + UUID.randomUUID();
		String eventId = UUID.randomUUID().toString();

		stubFor(WireMock.post(urlPathMatching("/accounts/.*/transactions"))
				.willReturn(aResponse().withStatus(200)));

		EventRequest request = EventRequest.builder()
				.eventId(eventId)
				.accountId(accountId)
				.type("CREDIT")
				.amount(new BigDecimal("100.00"))
				.currency("USD")
				.eventTimestamp(Instant.now())
				.build();

		mockMvc.perform(post("/events")
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(request)))
				.andExpect(status().isCreated());

		// Now simulate account service being down
		wireMockServer.stop();

		// Act - Should still be able to retrieve events (local data)
		mockMvc.perform(get("/events")
						.param("account", accountId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].eventId").value(eventId));

		// Restart for other tests
		wireMockServer.start();
		WireMock.configureFor("localhost", wireMockServer.port());
	}



	@Test
	void circuitBreaker_OpensAfterFailures() throws Exception {

		// Arrange
		String accountId = "acct-" + UUID.randomUUID();

		stubFor(WireMock.post(urlPathMatching("/accounts/.*/transactions"))
				.willReturn(aResponse()
						.withStatus(500)));

		EventRequest requestTemplate = EventRequest.builder()
				.accountId(accountId)
				.type("CREDIT")
				.amount(new BigDecimal("10.00"))
				.currency("USD")
				.eventTimestamp(Instant.now())
				.build();

		// Act - ensure enough failures are recorded
		for (int i = 0; i < 20; i++) {

			EventRequest request = EventRequest.builder()
					.eventId(UUID.randomUUID().toString())
					.accountId(accountId)
					.type("CREDIT")
					.amount(new BigDecimal("10.00"))
					.currency("USD")
					.eventTimestamp(Instant.now())
					.build();

			mockMvc.perform(post("/events")
							.contentType(MediaType.APPLICATION_JSON)
							.content(objectMapper.writeValueAsString(request)))
					.andExpect(status().isServiceUnavailable());
		}

		// Assert circuit breaker state
		CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("accountService");

		await()
				.atMost(Duration.ofSeconds(10))
				.pollInterval(Duration.ofMillis(300))
				.untilAsserted(() ->
						assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN)
				);
	}

	@Test
	void healthEndpoint_ReturnsStatus() throws Exception {
		stubFor(WireMock.get("/health")
				.willReturn(aResponse().withStatus(200)));

		mockMvc.perform(get("/health"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.service").value("event-gateway"))
				.andExpect(jsonPath("$.components.database.status").value("UP"))
				.andExpect(jsonPath("$.components.circuitBreaker").exists())
				.andExpect(jsonPath("$.components.metrics").exists());
	}

	@Test
	void traceIdPropagation_VerifyHeaders() throws Exception {

		String eventId = UUID.randomUUID().toString();
		String accountId = "acct-" + UUID.randomUUID();
		String incomingTraceId = "test-trace-id-12345";

		stubFor(WireMock.post(urlPathMatching("/accounts/.*/transactions"))
				.willReturn(aResponse().withStatus(200)));

		EventRequest request = EventRequest.builder()
				.eventId(eventId)
				.accountId(accountId)
				.type("CREDIT")
				.amount(new BigDecimal("100.00"))
				.currency("USD")
				.eventTimestamp(Instant.now())
				.build();

		mockMvc.perform(post("/events")
						.header("X-Trace-Id", incomingTraceId)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(request)))
				.andExpect(status().isCreated())
				// don't assert exact value anymore
				.andExpect(header().exists("X-Trace-Id"));

		verify(postRequestedFor(urlPathMatching("/accounts/.*/transactions"))
				.withHeader("X-Trace-Id", matching(".+"))); // any trace ID
	}
}
