package com.kakum.lodge.model;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** The half-open [checkIn, checkOut) rule from API_DESIGN.md §4.4, against a stay of 20–23 Dec. */
class BookingOverlapTest {

    private final Booking existing = new Booking(1L, 2L,
            LocalDate.parse("2026-12-20"), LocalDate.parse("2026-12-23"), 2, "Guest", "0200000000", null);

    @ParameterizedTest(name = "{0} → {1}: overlaps={2}")
    @CsvSource({
            "2026-12-21, 2026-12-22, true",   // inside
            "2026-12-18, 2026-12-21, true",   // overlaps the start
            "2026-12-22, 2026-12-26, true",   // overlaps the end
            "2026-12-18, 2026-12-26, true",   // surrounds
            "2026-12-20, 2026-12-23, true",   // identical
            "2026-12-22, 2026-12-23, true",   // last night only
            "2026-12-23, 2026-12-25, false",  // adjacent: starts on check-out day
            "2026-12-17, 2026-12-20, false",  // adjacent: ends on check-in day
            "2026-12-24, 2026-12-26, false",  // entirely after
            "2026-12-10, 2026-12-12, false"   // entirely before
    })
    void appliesTheHalfOpenIntervalRule(LocalDate checkIn, LocalDate checkOut, boolean expected) {
        assertThat(existing.overlaps(checkIn, checkOut)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "symmetric for {0} → {1}")
    @CsvSource({"2026-12-21, 2026-12-22", "2026-12-23, 2026-12-25", "2026-12-18, 2026-12-26"})
    void isSymmetric(LocalDate checkIn, LocalDate checkOut) {
        Booking other = new Booking(2L, 2L, checkIn, checkOut, 1, "Other", "0200000001", null);

        assertThat(existing.overlaps(other.getCheckIn(), other.getCheckOut()))
                .isEqualTo(other.overlaps(existing.getCheckIn(), existing.getCheckOut()));
    }
}
