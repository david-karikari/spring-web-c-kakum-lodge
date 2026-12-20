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
import java.util.Optional;

@Service
public class BookingService {

    private final BookingRepository bookings;
    private final CabinRepository cabins;
    private final BookingPriceCalculator pricing;
    private final CabinLockRegistry locks;
    private final IdempotencyRegistry idempotency;

    public BookingService(BookingRepository bookings, CabinRepository cabins, BookingPriceCalculator pricing,
                          CabinLockRegistry locks, IdempotencyRegistry idempotency) {
        this.bookings = bookings;
        this.cabins = cabins;
        this.pricing = pricing;
        this.locks = locks;
        this.idempotency = idempotency;
    }

    public List<BookingResponse> list(Long cabinId) {
        List<Booking> found = cabinId == null ? bookings.findAll() : bookings.findByCabinId(cabinId);
        return found.stream().map(BookingService::toResponse).toList();
    }

    public BookingResponse get(Long id) { return toResponse(find(id)); }

    /**
     * Creates a booking. With an {@code idempotencyKey}, a repeated identical request replays the first
     * result instead of creating again. The key is always locked before any cabin lock (fixed lock order).
     */
    public CreateBookingResult create(BookingRequest r, String idempotencyKey) {
        if (idempotencyKey == null) {
            return new CreateBookingResult(createBooking(r), false);
        }
        return idempotency.createOnce(idempotencyKey, r, () -> createBooking(r));
    }

    private BookingResponse createBooking(BookingRequest r) {
        requireCabinExists(r.cabinId());                 // unknown cabins get 404 without a lock being created
        return locks.withLock(r.cabinId(), () -> createHoldingLock(r));
    }

    /**
     * Updates a booking while holding the locks of both its current cabin and its target cabin.
     * Read-lock-recheck-retry: the current cabin is only known after reading the booking, and a concurrent
     * update may move the booking between that read and acquiring the lock. So the booking is re-read under
     * the lock; if it is no longer in the cabin we locked, the locks are released and we start again.
     */
    public BookingResponse update(Long id, BookingRequest r) {
        while (true) {
            Booking current = find(id);
            requireCabinExists(r.cabinId());
            Long lockedCabinId = current.getCabinId();
            Optional<BookingResponse> updated = locks.withLocks(List.of(lockedCabinId, r.cabinId()),
                    () -> updateHoldingLocks(id, lockedCabinId, r));
            if (updated.isPresent()) {
                return updated.get();
            }
        }
    }

    /** Cancels a booking under the lock of the cabin it is in, using the same read-lock-recheck-retry as update. */
    public void delete(Long id) {
        while (true) {
            Long lockedCabinId = find(id).getCabinId();
            boolean cancelled = locks.withLock(lockedCabinId, () -> cancelHoldingLock(id, lockedCabinId));
            if (cancelled) {
                return;
            }
        }
    }

    private BookingResponse createHoldingLock(BookingRequest r) {
        Cabin cabin = findCabin(r.cabinId());            // read under the lock: the rate current right now
        requireValidDates(r);
        requireNoOverlap(r, null);
        BigDecimal price = pricing.priceFor(cabin, r.checkIn(), r.checkOut());
        Booking saved = bookings.save(toBooking(null, r, price));
        return toResponse(saved);
    }

    /** @return the updated booking, or empty if the booking moved to another cabin before we locked (retry). */
    private Optional<BookingResponse> updateHoldingLocks(Long id, Long lockedCabinId, BookingRequest r) {
        Booking current = find(id);                      // re-read under the lock; 404 if cancelled meanwhile
        if (!current.getCabinId().equals(lockedCabinId)) {
            return Optional.empty();
        }
        Cabin cabin = findCabin(r.cabinId());
        requireValidDates(r);
        requireNoOverlap(r, id);
        Booking requested = toBooking(id, r, null);
        BigDecimal price = requested.isSameStayAs(current)
                ? current.getTotalPrice()                                   // guest details only: price stands
                : pricing.priceFor(cabin, r.checkIn(), r.checkOut());       // different stay: re-price (D3)
        Booking saved = bookings.save(toBooking(id, r, price));
        return Optional.of(toResponse(saved));
    }

    /** @return true once cancelled, or false if the booking moved to another cabin before we locked (retry). */
    private boolean cancelHoldingLock(Long id, Long lockedCabinId) {
        Booking current = find(id);                      // re-read under the lock; 404 if cancelled meanwhile
        if (!current.getCabinId().equals(lockedCabinId)) {
            return false;
        }
        bookings.deleteById(id);
        return true;
    }

    private void requireCabinExists(Long cabinId) {
        if (!cabins.existsById(cabinId)) {
            throw new NotFoundException("Cabin " + cabinId + " not found");
        }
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
