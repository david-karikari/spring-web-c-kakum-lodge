package com.kakum.lodge.service;

import com.kakum.lodge.dto.BookingRequest;
import com.kakum.lodge.dto.BookingResponse;
import com.kakum.lodge.exception.BadRequestException;
import com.kakum.lodge.exception.ConflictException;
import com.kakum.lodge.exception.NotFoundException;
import com.kakum.lodge.model.Booking;
import com.kakum.lodge.model.Cabin;
import com.kakum.lodge.repository.BookingRepository;
import com.kakum.lodge.repository.CabinRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;

@Service
public class BookingService {

    private final BookingRepository bookings;
    private final CabinRepository cabins;
    private final BookingPriceCalculator pricing;

    public BookingService(BookingRepository bookings, CabinRepository cabins, BookingPriceCalculator pricing) {
        this.bookings = bookings;
        this.cabins = cabins;
        this.pricing = pricing;
    }

    public List<BookingResponse> list(Long cabinId) {
        List<Booking> found = cabinId == null ? bookings.findAll() : bookings.findByCabinId(cabinId);
        return found.stream().map(BookingService::toResponse).toList();
    }

    public BookingResponse get(Long id) { return toResponse(find(id)); }

    public BookingResponse create(BookingRequest r) {
        Cabin cabin = findCabin(r.cabinId());
        requireValidDates(r);
        requireNoOverlap(r, null);
        BigDecimal price = pricing.priceFor(cabin, r.checkIn(), r.checkOut());
        Booking saved = bookings.save(toBooking(null, r, price));
        return toResponse(saved);
    }

    public BookingResponse update(Long id, BookingRequest r) {
        Booking current = find(id);
        Cabin cabin = findCabin(r.cabinId());
        requireValidDates(r);
        requireNoOverlap(r, id);
        Booking changed = toBooking(id, r, null);
        BigDecimal price = changed.isSameStayAs(current)
                ? current.getTotalPrice()                                   // guest details only: price stands
                : pricing.priceFor(cabin, r.checkIn(), r.checkOut());       // different stay: re-price (D3)
        Booking saved = bookings.save(toBooking(id, r, price));
        return toResponse(saved);
    }

    public void delete(Long id) {
        find(id);
        bookings.deleteById(id);
    }

    private Cabin findCabin(Long cabinId) {
        return cabins.findById(cabinId).orElseThrow(() -> new NotFoundException("Cabin " + cabinId + " not found"));
    }

    private static void requireValidDates(BookingRequest r) {
        if (!r.checkOut().isAfter(r.checkIn())) {
            throw new BadRequestException("Check-out must be after check-in");
        }
    }

    /**
     * Rejects the requested stay if it shares a night with another active booking for the same cabin.
     * {@code excludedBookingId} is the booking being updated (so it never conflicts with itself), or null.
     * The message names only the clashing dates, never the other guest's details.
     */
    private void requireNoOverlap(BookingRequest r, Long excludedBookingId) {
        bookings.findByCabinId(r.cabinId()).stream()
                .filter(existing -> !existing.getId().equals(excludedBookingId))
                .filter(existing -> existing.overlaps(r.checkIn(), r.checkOut()))
                .findFirst()
                .ifPresent(existing -> {
                    throw new ConflictException("Cabin " + r.cabinId() + " is already booked from "
                            + existing.getCheckIn() + " to " + existing.getCheckOut());
                });
    }

    private Booking find(Long id) {
        return bookings.findById(id).orElseThrow(() -> new NotFoundException("Booking " + id + " not found"));
    }

    private static Booking toBooking(Long id, BookingRequest r, BigDecimal totalPrice) {
        return new Booking(id, r.cabinId(), r.checkIn(), r.checkOut(), r.guests(), r.guestName(), r.phone(), totalPrice);
    }

    static BookingResponse toResponse(Booking b) {
        return new BookingResponse(b.getId(), b.getCabinId(), b.getCheckIn(), b.getCheckOut(),
                b.getGuests(), b.getGuestName(), b.getPhone(), b.getNights(), b.getTotalPrice());
    }
}
