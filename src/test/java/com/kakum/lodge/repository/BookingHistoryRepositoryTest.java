package com.kakum.lodge.repository;

import com.kakum.lodge.model.Booking;
import com.kakum.lodge.model.BookingEvent;
import com.kakum.lodge.model.BookingEventType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BookingHistoryRepositoryTest {

    private final BookingHistoryRepository repository = new BookingHistoryRepository();
    private final Instant t0 = Instant.parse("2026-12-20T10:00:00Z");

    private static Booking booking(String checkOut) {
        return new Booking(7L, 3L, LocalDate.parse("2027-01-08"), LocalDate.parse(checkOut), 2,
                "Nana Asante", "0277001122", new BigDecimal("3600.00"));
    }

    @Test
    void returnsEventsOldestFirstWithIncreasingIds() {
        repository.append(7L, BookingEventType.CREATED, t0, null, booking("2027-01-11"));
        repository.append(7L, BookingEventType.UPDATED, t0.plusSeconds(1), booking("2027-01-11"), booking("2027-01-12"));
        repository.append(7L, BookingEventType.CANCELLED, t0.plusSeconds(2), booking("2027-01-12"), null);

        List<BookingEvent> events = repository.findByBookingId(7L);

        assertThat(events).extracting(BookingEvent::type)
                .containsExactly(BookingEventType.CREATED, BookingEventType.UPDATED, BookingEventType.CANCELLED);
        assertThat(events).extracting(BookingEvent::eventId).isSorted().doesNotHaveDuplicates();
    }

    @Test
    void keepsBeforeAndAfterSnapshots() {
        Booking before = booking("2027-01-11");
        Booking after = booking("2027-01-12");

        BookingEvent event = repository.append(7L, BookingEventType.UPDATED, t0, before, after);

        assertThat(event.before()).isSameAs(before);
        assertThat(event.after()).isSameAs(after);
        assertThat(event.bookingId()).isEqualTo(7L);
        assertThat(event.occurredAt()).isEqualTo(t0);
    }

    @Test
    void returnsAnImmutableCopyUnaffectedByLaterAppends() {
        repository.append(7L, BookingEventType.CREATED, t0, null, booking("2027-01-11"));
        List<BookingEvent> snapshot = repository.findByBookingId(7L);

        repository.append(7L, BookingEventType.CANCELLED, t0.plusSeconds(1), booking("2027-01-11"), null);

        assertThat(snapshot).hasSize(1);
        assertThatThrownBy(() -> snapshot.add(null)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void keepsEachBookingsHistorySeparate() {
        repository.append(7L, BookingEventType.CREATED, t0, null, booking("2027-01-11"));
        repository.append(8L, BookingEventType.CREATED, t0, null, booking("2027-01-11"));

        assertThat(repository.findByBookingId(7L)).hasSize(1);
        assertThat(repository.findByBookingId(8L)).hasSize(1);
    }

    @Test
    void anUnknownBookingHasNoHistory() {
        assertThat(repository.findByBookingId(99L)).isEmpty();
    }
}
