package com.eventledger.gateway.service;

import com.eventledger.gateway.client.AccountServiceClient;
import com.eventledger.gateway.domain.Event;
import com.eventledger.gateway.domain.EventType;
import com.eventledger.gateway.dto.*;
import com.eventledger.gateway.exception.*;
import com.eventledger.gateway.repository.EventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class EventService {

    private final EventRepository eventRepository;
    private final AccountServiceClient accountServiceClient;
    private final ObjectMapper objectMapper;

    // Custom metrics
    private final AtomicLong eventsReceived = new AtomicLong(0);
    private final AtomicLong eventsProcessed = new AtomicLong(0);
    private final AtomicLong duplicateEvents = new AtomicLong(0);
    private final AtomicLong processingErrors = new AtomicLong(0);

    private static final Logger log =
            LoggerFactory.getLogger(EventService.class);
    @Transactional
    public EventResponse submitEvent(EventRequest request) {
        String traceId = MDC.get("traceId");
        log.info("Processing event submission: eventId={}, accountId={}, traceId={}",
                request.getEventId(), request.getAccountId(), traceId);

        eventsReceived.incrementAndGet();

        // Check for duplicate
        Optional<Event> existingEvent = eventRepository.findById(request.getEventId());
        if (existingEvent.isPresent()) {
            log.info("Duplicate event detected: eventId={}", request.getEventId());
            duplicateEvents.incrementAndGet();
            throw new DuplicateEventException(request.getEventId(), toResponse(existingEvent.get()));
        }

        // Create and save event
        Event event = createEvent(request);
        event = eventRepository.save(event);
        log.info("Event saved: eventId={}", event.getEventId());

        // Apply transaction to account service
        try {
            TransactionRequest txRequest = TransactionRequest.builder()
                    .eventId(event.getEventId())
                    .type(event.getType().name())
                    .amount(event.getAmount())
                    .currency(event.getCurrency())
                    .eventTimestamp(event.getEventTimestamp())
                    .build();

            accountServiceClient.applyTransaction(event.getAccountId(), txRequest);

            event.setProcessed(true);
            event = eventRepository.save(event);
            eventsProcessed.incrementAndGet();

            log.info("Event fully processed: eventId={}", event.getEventId());

        } catch (AccountServiceUnavailableException e) {
            processingErrors.incrementAndGet();
            log.error("Account service unavailable while processing event: eventId={}", event.getEventId());
            throw e;
        }

        return toResponse(event);
    }

    @Transactional(readOnly = true)
    public EventResponse getEvent(String eventId) {
        String traceId = MDC.get("traceId");
        log.info("Fetching event: eventId={}, traceId={}", eventId, traceId);

        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new EventNotFoundException(eventId));

        return toResponse(event);
    }

    @Transactional(readOnly = true)
    public List<EventResponse> getEventsByAccount(String accountId) {
        String traceId = MDC.get("traceId");
        log.info("Fetching events for account: accountId={}, traceId={}", accountId, traceId);

        List<Event> events = eventRepository.findByAccountIdOrderByEventTimestampAsc(accountId);

        return events.stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    public BalanceResponse getBalance(String accountId) {
        return accountServiceClient.getBalance(accountId);
    }

    public Map<String, Long> getMetrics() {
        return Map.of(
                "eventsReceived", eventsReceived.get(),
                "eventsProcessed", eventsProcessed.get(),
                "duplicateEvents", duplicateEvents.get(),
                "processingErrors", processingErrors.get()
        );
    }

    private Event createEvent(EventRequest request) {
        String metadataJson = null;
        if (request.getMetadata() != null) {
            try {
                metadataJson = objectMapper.writeValueAsString(request.getMetadata());
            } catch (JsonProcessingException e) {
                log.warn("Failed to serialize metadata for eventId={}", request.getEventId());
            }
        }

        return Event.builder()
                .eventId(request.getEventId())
                .accountId(request.getAccountId())
                .type(EventType.valueOf(request.getType()))
                .amount(request.getAmount())
                .currency(request.getCurrency().toUpperCase())
                .eventTimestamp(request.getEventTimestamp())
                .metadata(metadataJson)
                .processed(false)
                .build();
    }

    private EventResponse toResponse(Event event) {
        Map<String, Object> metadata = null;
        if (event.getMetadata() != null) {
            try {
                metadata = objectMapper.readValue(event.getMetadata(), Map.class);
            } catch (JsonProcessingException e) {
                log.warn("Failed to deserialize metadata for eventId={}", event.getEventId());
            }
        }

        return EventResponse.builder()
                .eventId(event.getEventId())
                .accountId(event.getAccountId())
                .type(event.getType().name())
                .amount(event.getAmount())
                .currency(event.getCurrency())
                .eventTimestamp(event.getEventTimestamp())
                .metadata(metadata)
                .createdAt(event.getCreatedAt())
                .processed(event.isProcessed())
                .build();
    }
}
