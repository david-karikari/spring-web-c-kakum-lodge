package com.kakum.lodge.service;

import com.kakum.lodge.dto.BookingRequest;
import com.kakum.lodge.dto.BookingResponse;
import com.kakum.lodge.exception.BadRequestException;
import com.kakum.lodge.exception.ConflictException;
import com.kakum.lodge.exception.NotFoundException;
import com.kakum.lodge.model.Booking;
import com.kakum.lodge.repository.BookingRepository;
import com.kakum.lodge.repository.CabinRepository;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class BookingService {

    private final BookingRepository bookings;
    private final CabinRepository cabins;

    public BookingService(BookingRepository bookings, CabinRepository cabins) {
        this.bookings = bookings;
        this.cabins = cabins;
    }

    public List<BookingResponse> list(Long cabinId) {
        List<Booking> found = cabinId == null ? bookings.findAll() : bookings.findByCabinId(cabinId);
        return found.stream().map(BookingService::toResponse).toList();
    }

    public BookingResponse get(Long id) { return toResponse(find(id)); }

    public BookingResponse create(BookingRequest r) {
        checkRequest(r);
        requireNoOverlap(r, null);
        Booking saved = bookings.save(new Booking(null, r.cabinId(), r.checkIn(), r.checkOut(),
                r.guests(), r.guestName(), r.phone()));
        return toResponse(saved);
    }

    public BookingResponse update(Long id, BookingRequest r) {
        find(id);
        checkRequest(r);
        requireNoOverlap(r, id);
        Booking saved = bookings.save(new Booking(id, r.cabinId(), r.checkIn(), r.checkOut(),
                r.guests(), r.guestName(), r.phone()));
        return toResponse(saved);
    }

    public void delete(Long id) {
        find(id);
        bookings.deleteById(id);
    }

    private void checkRequest(BookingRequest r) {
        if (!cabins.existsById(r.cabinId())) {
            throw new NotFoundException("Cabin " + r.cabinId() + " not found");
        }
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

    static BookingResponse toResponse(Booking b) {
        return new BookingResponse(b.getId(), b.getCabinId(), b.getCheckIn(), b.getCheckOut(),
                b.getGuests(), b.getGuestName(), b.getPhone());
    }
}
