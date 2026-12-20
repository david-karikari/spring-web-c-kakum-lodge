package com.kakum.lodge.dto;

import com.kakum.lodge.model.BookingEventType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** One history entry as returned by the API; snapshots use the same shape as the booking endpoints. */
public record BookingEventResponse(
        Long eventId,
        Long bookingId,
        BookingEventType type,
        @Schema(description = "When the change was recorded (UTC)") Instant occurredAt,
        @Schema(description = "The booking before the change; null for CREATED", nullable = true) BookingResponse before,
        @Schema(description = "The booking after the change; null for CANCELLED", nullable = true) BookingResponse after) {
}
