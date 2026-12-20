package com.kakum.lodge.repository;

import com.kakum.lodge.model.Booking;
import com.kakum.lodge.model.BookingEvent;
import com.kakum.lodge.model.BookingEventType;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Append-only booking history, kept separately from the active bookings so cancelled bookings can be
 * reconstructed without ever appearing in the normal booking endpoints. Events are never changed or removed.
 */
@Repository
public class BookingHistoryRepository {

    private final Map<Long, List<BookingEvent>> eventsByBooking = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    public BookingEvent append(Long bookingId, BookingEventType type, Instant occurredAt, Booking before, Booking after) {
        BookingEvent event = new BookingEvent(sequence.incrementAndGet(), bookingId, type, occurredAt, before, after);
        // CopyOnWriteArrayList: writes are rare, and readers can iterate safely while a write happens.
        eventsByBooking.computeIfAbsent(bookingId, id -> new CopyOnWriteArrayList<>()).add(event);
        return event;
    }

    /** The booking's events, oldest first, as an immutable copy (later appends do not change it). */
    public List<BookingEvent> findByBookingId(Long bookingId) {
        return List.copyOf(eventsByBooking.getOrDefault(bookingId, List.of()));
    }
}
