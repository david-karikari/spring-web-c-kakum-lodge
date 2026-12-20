package com.kakum.lodge.service;

import com.kakum.lodge.model.Cabin;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/**
 * Works out the total price of a stay. The single place pricing rules live.
 *
 * <p>The total is the sum of the rate for each night in {@code [checkIn, checkOut)}. Today every night
 * costs the cabin's flat nightly rate; seasonal pricing later means changing only {@link #rateFor}.
 */
@Component
public class BookingPriceCalculator {

    static final int MONEY_SCALE = 2;

    public BigDecimal priceFor(Cabin cabin, LocalDate checkIn, LocalDate checkOut) {
        if (!checkOut.isAfter(checkIn)) {
            throw new IllegalArgumentException("Check-out must be after check-in");
        }
        return checkIn.datesUntil(checkOut)
                .map(night -> rateFor(cabin, night))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /** The rate charged for one night. The extension point for seasonal pricing. */
    private BigDecimal rateFor(Cabin cabin, LocalDate night) {
        return cabin.getNightlyRate();
    }
}
