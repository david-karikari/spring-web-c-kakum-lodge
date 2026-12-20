package com.kakum.lodge.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

public class Booking {
    private final Long id;
    private final Long cabinId;
    private final LocalDate checkIn;
    private final LocalDate checkOut;
    private final int guests;
    private final String guestName;
    private final String phone;
    private final BigDecimal totalPrice;

    public Booking(Long id, Long cabinId, LocalDate checkIn, LocalDate checkOut,
                   int guests, String guestName, String phone, BigDecimal totalPrice) {
        this.id = id;
        this.cabinId = cabinId;
        this.checkIn = checkIn;
        this.checkOut = checkOut;
        this.guests = guests;
        this.guestName = guestName;
        this.phone = phone;
        this.totalPrice = totalPrice;
    }

    public Long getId() { return id; }
    public Long getCabinId() { return cabinId; }
    public LocalDate getCheckIn() { return checkIn; }
    public LocalDate getCheckOut() { return checkOut; }
    public int getGuests() { return guests; }
    public String getGuestName() { return guestName; }
    public String getPhone() { return phone; }
    /** The price agreed when the stay was booked (or last re-priced); never recomputed on read. */
    public BigDecimal getTotalPrice() { return totalPrice; }

    /** Number of nights in the half-open stay {@code [checkIn, checkOut)}. */
    public int getNights() { return Math.toIntExact(ChronoUnit.DAYS.between(checkIn, checkOut)); }

    /** A copy of this booking carrying the given id; used by the repository when it assigns ids. */
    public Booking withId(Long newId) {
        return new Booking(newId, cabinId, checkIn, checkOut, guests, guestName, phone, totalPrice);
    }

    /** Whether this booking is for the same cabin and the same stay dates as {@code other}. */
    public boolean isSameStayAs(Booking other) {
        return cabinId.equals(other.cabinId) && checkIn.equals(other.checkIn) && checkOut.equals(other.checkOut);
    }

    /**
     * Whether this stay shares at least one night with the stay {@code [otherCheckIn, otherCheckOut)}.
     * Stays are half-open intervals: the check-out day is not a night of the stay, so a stay ending
     * on the day another begins does not overlap it.
     */
    public boolean overlaps(LocalDate otherCheckIn, LocalDate otherCheckOut) {
        return checkIn.isBefore(otherCheckOut) && otherCheckIn.isBefore(checkOut);
    }
}
