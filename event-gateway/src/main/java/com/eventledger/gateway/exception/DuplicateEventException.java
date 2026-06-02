package com.eventledger.gateway.exception;

import com.eventledger.gateway.dto.EventResponse;
import lombok.Getter;

@Getter
public class DuplicateEventException extends RuntimeException {
    private final String eventId;
    private final EventResponse existingEvent;

    public DuplicateEventException(String eventId, EventResponse existingEvent) {
        super("Duplicate event: " + eventId);
        this.eventId = eventId;
        this.existingEvent = existingEvent;
    }
}
