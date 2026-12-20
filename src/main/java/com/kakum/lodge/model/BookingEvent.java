package com.kakum.lodge.model;

import java.time.Instant;

/**
 * One entry in a booking's append-only history. {@code before} and {@code after} are immutable
 * snapshots of the whole booking (including its agreed price): {@code before} is null for CREATED,
 * {@code after} is null for CANCELLED.
 */
public record BookingEvent(Long eventId, Long bookingId, BookingEventType type, Instant occurredAt,
                           Booking before, Booking after) {
}
