package com.kakum.lodge.service;

import com.kakum.lodge.model.Booking;
import com.kakum.lodge.model.Cabin;
import com.kakum.lodge.repository.BookingRepository;
import com.kakum.lodge.repository.CabinRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BookingPriceCalculatorTest {

    private final BookingPriceCalculator calculator = new BookingPriceCalculator();

    private static Cabin cabinAt(String rate) {
        return new Cabin(1L, "Test", 2, new BigDecimal(rate));
    }

    @Test
    void chargesTheNightlyRateForEachNightOfTheStay() {
        BigDecimal total = calculator.priceFor(cabinAt("900.00"),
                LocalDate.parse("2026-12-20"), LocalDate.parse("2026-12-23"));

        assertThat(total).isEqualByComparingTo("2700.00");
    }

    @Test
    void doesNotChargeForTheCheckOutDay() {
        BigDecimal oneNight = calculator.priceFor(cabinAt("650.00"),
                LocalDate.parse("2026-12-27"), LocalDate.parse("2026-12-28"));

        assertThat(oneNight).isEqualByComparingTo("650.00");
    }

    @Test
    void returnsAMoneyAmountWithScaleTwo() {
        BigDecimal total = calculator.priceFor(cabinAt("650"),
                LocalDate.parse("2026-12-27"), LocalDate.parse("2026-12-29"));

        assertThat(total).hasToString("1300.00");
        assertThat(total.scale()).isEqualTo(2);
    }

    @Test
    void roundsHalfUpAfterSummingTheNights() {
        // 3 x 100.005 = 300.015 -> 300.02 (HALF_UP). Rounding each night first would give 300.03.
        BigDecimal total = calculator.priceFor(cabinAt("100.005"),
                LocalDate.parse("2027-01-01"), LocalDate.parse("2027-01-04"));

        assertThat(total).hasToString("300.02");
    }

    @Test
    void spansMonthAndYearBoundaries() {
        BigDecimal total = calculator.priceFor(cabinAt("1200.00"),
                LocalDate.parse("2026-12-30"), LocalDate.parse("2027-01-02"));

        assertThat(total).isEqualByComparingTo("3600.00");
    }

    @Test
    void refusesAStayWithoutNights() {
        LocalDate day = LocalDate.parse("2027-01-01");

        assertThatThrownBy(() -> calculator.priceFor(cabinAt("100.00"), day, day))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void seededBookingPricesMatchTheSeededCabinRates() {
        CabinRepository cabins = new CabinRepository();
        BookingRepository bookings = new BookingRepository();

        for (Booking seeded : bookings.findAll()) {
            Cabin cabin = cabins.findById(seeded.getCabinId()).orElseThrow();
            assertThat(seeded.getTotalPrice())
                    .as("booking %d", seeded.getId())
                    .isEqualTo(calculator.priceFor(cabin, seeded.getCheckIn(), seeded.getCheckOut()));
        }
        assertThat(bookings.findById(1L).orElseThrow().getTotalPrice()).hasToString("2700.00");
        assertThat(bookings.findById(2L).orElseThrow().getTotalPrice()).hasToString("1300.00");
    }
}
