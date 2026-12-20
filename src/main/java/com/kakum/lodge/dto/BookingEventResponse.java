package com.kakum.lodge.dto;

import com.kakum.lodge.model.BookingEventType;

import java.time.Instant;

/** One history entry as returned by the API; snapshots use the same shape as the booking endpoints. */
public record BookingEventResponse(Long eventId, Long bookingId, BookingEventType type, Instant occurredAt,
                                   BookingResponse before, BookingResponse after) {
}
