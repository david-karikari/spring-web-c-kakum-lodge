package com.kakum.lodge.service;

import com.kakum.lodge.dto.BookingRequest;
import com.kakum.lodge.dto.BookingResponse;
import com.kakum.lodge.dto.CabinRequest;
import com.kakum.lodge.exception.ConflictException;
import com.kakum.lodge.exception.NotFoundException;
import com.kakum.lodge.model.Booking;
import com.kakum.lodge.model.BookingEvent;
import com.kakum.lodge.model.BookingEventType;
import com.kakum.lodge.model.Cabin;
import com.kakum.lodge.repository.BookingHistoryRepository;
import com.kakum.lodge.repository.BookingRepository;
import com.kakum.lodge.repository.CabinRepository;
import com.kakum.lodge.support.Concurrently;
import com.kakum.lodge.support.Concurrently.Outcome;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * BookingService and CabinService wired with real in-memory repositories (no Spring), driven by many threads.
 * Assertions check the final stored state, not only what each call returned. Racy scenarios are repeated
 * so an interleaving the locks failed to prevent has many chances to show up; passing runs are evidence,
 * not proof.
 */
@Timeout(60)
class BookingServiceConcurrencyTest {

    private static final int REPEATS = 50;
    private static final int THREADS = 16;

    private CabinRepository cabins = new CabinRepository();
    private BookingRepository bookings = new BookingRepository();
    private BookingHistoryRepository history = new BookingHistoryRepository();
    private CabinLockRegistry locks = new CabinLockRegistry();
    private BookingPriceCalculator pricing = new BookingPriceCalculator();
    private BookingService service;
    private CabinService cabinService;

    BookingServiceConcurrencyTest() {
        wire();
    }

    /** (Re)builds the services from the current collaborator fields, after a test swaps one for a test double. */
    private void wire() {
        IdempotencyRegistry idempotency = new IdempotencyRegistry(Clock.systemUTC(), Duration.ofHours(24));
        service = new BookingService(bookings, cabins, history, pricing, locks, idempotency, Clock.systemUTC());
        cabinService = new CabinService(cabins, locks);
    }

    private static BookingRequest request(long cabinId, String checkIn, String checkOut, String guestName) {
        return new BookingRequest(cabinId, LocalDate.parse(checkIn), LocalDate.parse(checkOut), 2, guestName, "0200000000");
    }

    private static BookingRequest moveTo(Booking b, long cabinId) {
        return new BookingRequest(cabinId, b.getCheckIn(), b.getCheckOut(), b.getGuests(), b.getGuestName(), b.getPhone());
    }

    private Booking stored(long id) {
        return bookings.findById(id).orElseThrow();
    }

    /** The invariant the locks exist to protect: no two active bookings for a cabin share a night. */
    private void assertNoCabinIsDoubleBooked() {
        List<Booking> all = bookings.findAll();
        for (Booking a : all) {
            for (Booking b : all) {
                if (a.getId() < b.getId() && a.getCabinId().equals(b.getCabinId())) {
                    assertThat(a.overlaps(b.getCheckIn(), b.getCheckOut()))
                            .as("bookings %d and %d double-book cabin %d", a.getId(), b.getId(), a.getCabinId())
                            .isFalse();
                }
            }
        }
    }

    // ---------------------------------------------------------------- creation

    @RepeatedTest(REPEATS)
    void concurrentOverlappingCreatesForOneCabinProduceExactlyOneBooking() throws Exception {
        List<Callable<BookingResponse>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            String checkOut = "2027-03-0" + (2 + i % 7);           // all share the night of 1 March
            String guest = "Guest " + i;
            tasks.add(() -> service.create(request(3, "2027-03-01", checkOut, guest), null).booking());
        }

        List<Outcome<BookingResponse>> outcomes = Concurrently.run(tasks);

        assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
        assertThat(outcomes).filteredOn(o -> !o.succeeded())
                .allSatisfy(o -> assertThat(o.failure()).isInstanceOf(ConflictException.class));
        List<Booking> cabinThree = bookings.findByCabinId(3L);
        assertThat(cabinThree).hasSize(1);
        assertThat(history.findByBookingId(cabinThree.getFirst().getId()))
                .extracting(BookingEvent::type).containsExactly(BookingEventType.CREATED);
        assertNoCabinIsDoubleBooked();
    }

    @RepeatedTest(REPEATS)
    void concurrentRequestsWithTheSameIdempotencyKeyCreateOneBooking() throws Exception {
        BookingRequest same = request(3, "2027-03-01", "2027-03-04", "Nana Asante");
        List<Callable<CreateBookingResult>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            tasks.add(() -> service.create(same, "retry-key"));
        }

        List<Outcome<CreateBookingResult>> outcomes = Concurrently.run(tasks);

        assertThat(outcomes).allMatch(Outcome::succeeded);
        assertThat(outcomes).extracting(o -> o.value().booking().id()).containsOnly(3L);
        assertThat(outcomes).filteredOn(o -> !o.value().replayed()).hasSize(1);
        assertThat(bookings.findByCabinId(3L)).hasSize(1);
        assertThat(history.findByBookingId(3L)).hasSize(1);
    }

    @Test
    void concurrentCreatesForDifferentCabinsAndNightsAllSucceed() throws Exception {
        List<Callable<BookingResponse>> tasks = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            long cabinId = 1 + i % 3;
            LocalDate night = LocalDate.parse("2027-05-01").plusDays(i);
            String guest = "Guest " + i;
            tasks.add(() -> service.create(
                    request(cabinId, night.toString(), night.plusDays(1).toString(), guest), null).booking());
        }

        assertThat(Concurrently.run(tasks)).allMatch(Outcome::succeeded);
        assertThat(bookings.findAll()).hasSize(2 + 30);
        assertNoCabinIsDoubleBooked();
    }

    // ---------------------------------------------------------------- updates across cabins

    @Test
    void movesInOpposingDirectionsBetweenCabinsDoNotDeadlock() throws Exception {
        // Four bookings on separate nights, so moves never conflict; each thread keeps moving its own booking.
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            LocalDate night = LocalDate.parse("2027-06-01").plusDays(i * 2L);
            ids.add(service.create(request(1 + i % 3, night.toString(), night.plusDays(1).toString(), "G" + i), null)
                    .booking().id());
        }
        int movesPerThread = 300;
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int t = 0; t < ids.size(); t++) {
            long id = ids.get(t);
            boolean ascending = t % 2 == 0;
            tasks.add(() -> {
                for (int move = 0; move < movesPerThread; move++) {
                    long target = ascending ? 1 + move % 3 : 3 - move % 3;
                    service.update(id, moveTo(stored(id), target));
                }
                return movesPerThread;
            });
        }

        assertThat(Concurrently.run(tasks)).allMatch(Outcome::succeeded);   // bounded: a deadlock fails here

        for (long id : ids) {
            List<BookingEvent> events = history.findByBookingId(id);
            assertThat(events).hasSize(1 + movesPerThread);
            assertThat(events.getLast().after().getCabinId()).isEqualTo(stored(id).getCabinId());
        }
        assertNoCabinIsDoubleBooked();
    }

    @RepeatedTest(REPEATS)
    void racingMovesOfSameDateBookingsNeverDoubleBookACabin() throws Exception {
        // Three bookings with identical dates, one per cabin: any move collides unless its target is empty.
        List<Long> ids = new ArrayList<>();
        for (long cabin = 1; cabin <= 3; cabin++) {
            ids.add(service.create(request(cabin, "2027-07-01", "2027-07-03", "G" + cabin), null).booking().id());
        }
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (long id : ids) {
            tasks.add(() -> {
                int moved = 0;
                for (int attempt = 0; attempt < 50; attempt++) {
                    try {
                        service.update(id, moveTo(stored(id), ThreadLocalRandom.current().nextLong(1, 4)));
                        moved++;
                    } catch (ConflictException expected) {
                        // the target cabin is taken for these dates
                    }
                }
                return moved;
            });
        }

        assertThat(Concurrently.run(tasks)).allMatch(Outcome::succeeded);
        assertNoCabinIsDoubleBooked();
        assertThat(ids).allSatisfy(id ->
                assertThat(history.findByBookingId(id).getLast().after()).isSameAs(stored(id)));
    }

    // ---------------------------------------------------------------- cancellation (Amendment A1)

    @RepeatedTest(REPEATS)
    void cancellationRacingAMoveLeavesAConsistentBookingAndHistory() throws Exception {
        long id = service.create(request(1, "2027-08-01", "2027-08-04", "Akua"), null).booking().id();
        Booking original = stored(id);

        List<Outcome<String>> outcomes = Concurrently.run(List.<Callable<String>>of(
                () -> { service.update(id, moveTo(original, 2)); return "moved"; },
                () -> { service.delete(id); return "cancelled"; }));

        assertThat(outcomes.get(1).succeeded()).as("cancel always succeeds").isTrue();
        assertThat(bookings.findById(id)).isEmpty();
        List<BookingEvent> events = history.findByBookingId(id);
        BookingEvent cancelled = events.getLast();
        assertThat(cancelled.type()).isEqualTo(BookingEventType.CANCELLED);
        if (outcomes.get(0).succeeded()) {
            // Move first: the cancellation found the booking in cabin 2 and recorded exactly that state.
            assertThat(events).extracting(BookingEvent::type).containsExactly(
                    BookingEventType.CREATED, BookingEventType.UPDATED, BookingEventType.CANCELLED);
            assertThat(cancelled.before()).isSameAs(events.get(1).after());
            assertThat(cancelled.before().getCabinId()).isEqualTo(2L);
        } else {
            // Cancel first: the move found nothing to move and changed nothing.
            assertThat(outcomes.get(0).failure()).isInstanceOf(NotFoundException.class);
            assertThat(events).extracting(BookingEvent::type)
                    .containsExactly(BookingEventType.CREATED, BookingEventType.CANCELLED);
            assertThat(cancelled.before().getCabinId()).isEqualTo(1L);
        }
    }

    @Test
    void cancellationRetriesUnderTheNewCabinLockWhenTheBookingMovesBeforeItLocks() {
        // Record which cabins each locked section takes.
        List<List<Long>> lockedSets = new CopyOnWriteArrayList<>();
        locks = new CabinLockRegistry() {
            @Override
            public <T> T withLocks(Collection<Long> cabinIds, Supplier<T> work) {
                lockedSets.add(cabinIds.stream().sorted().distinct().toList());
                return super.withLocks(cabinIds, work);
            }
        };
        // The first read inside delete() returns the booking in cabin 1, but moves it to cabin 2 just
        // before returning: exactly the window between delete's unlocked read and its lock acquisition.
        AtomicBoolean moveOnNextRead = new AtomicBoolean(false);
        bookings = new BookingRepository() {
            @Override
            public Optional<Booking> findById(Long bookingId) {
                Optional<Booking> read = super.findById(bookingId);
                if (moveOnNextRead.compareAndSet(true, false)) {
                    service.update(bookingId, moveTo(read.orElseThrow(), 2));   // concurrent move lands now
                }
                return read;                                                     // stale: still says cabin 1
            }
        };
        wire();
        long id = service.create(request(1, "2027-08-01", "2027-08-04", "Akua"), null).booking().id();
        lockedSets.clear();                               // only the cancellation's locking is of interest

        moveOnNextRead.set(true);
        service.delete(id);

        assertThat(lockedSets).containsExactly(
                List.of(1L, 2L),   // the move: both cabins
                List.of(1L),       // delete locks the cabin it read (stale), re-reads, sees cabin 2, backs off
                List.of(2L));      // delete retries and cancels under cabin 2's lock
        assertThat(bookings.findById(id)).isEmpty();
        BookingEvent cancelled = history.findByBookingId(id).getLast();
        assertThat(cancelled.type()).isEqualTo(BookingEventType.CANCELLED);
        assertThat(cancelled.before().getCabinId()).isEqualTo(2L);
    }

    // ---------------------------------------------------------------- cabin rate updates (Amendment A2)

    @Test
    void aRateUpdateWaitsForABookingBeingPricedForTheSameCabin() throws Exception {
        CompletableFuture<?>[] rateUpdate = new CompletableFuture<?>[1];
        pricing = new BookingPriceCalculator() {
            @Override
            public BigDecimal priceFor(Cabin cabin, LocalDate checkIn, LocalDate checkOut) {
                // While this booking is being priced, someone changes cabin 3's rate.
                rateUpdate[0] = CompletableFuture.runAsync(() -> cabinService.update(3L,
                        new CabinRequest("Forest Family", 6, new BigDecimal("1500.00"))));
                Concurrently.awaitQueuedOn(locks.lockFor(3L));        // the rate update is blocked on the lock
                assertThat(rateUpdate[0]).isNotDone();
                return super.priceFor(cabin, checkIn, checkOut);
            }
        };
        wire();

        BookingResponse booking = service.create(request(3, "2027-09-01", "2027-09-04", "Kojo"), null).booking();
        rateUpdate[0].get(10, TimeUnit.SECONDS);

        assertThat(booking.totalPrice()).isEqualByComparingTo("3600.00");              // 3 x old rate 1200.00
        assertThat(cabins.findById(3L).orElseThrow().getNightlyRate()).isEqualByComparingTo("1500.00");
        assertThat(stored(booking.id()).getTotalPrice()).isEqualByComparingTo("3600.00");
    }

    @RepeatedTest(REPEATS)
    void bookingsRacingARateChangeArePricedEntirelyAtTheOldOrTheNewRate() throws Exception {
        List<Callable<Object>> tasks = new ArrayList<>();
        tasks.add(() -> cabinService.update(3L, new CabinRequest("Forest Family", 6, new BigDecimal("1500.00"))));
        for (int i = 0; i < 8; i++) {
            LocalDate checkIn = LocalDate.parse("2027-10-01").plusDays(i * 2L);
            String guest = "Guest " + i;
            tasks.add(() -> service.create(request(3, checkIn.toString(), checkIn.plusDays(2).toString(), guest), null));
        }

        assertThat(Concurrently.run(tasks)).allMatch(Outcome::succeeded);

        assertThat(bookings.findByCabinId(3L)).hasSize(8)
                .allSatisfy(b -> assertThat(b.getTotalPrice()).isIn(new BigDecimal("2400.00"), new BigDecimal("3000.00")));
    }

    // ---------------------------------------------------------------- history failure (Amendment A3)

    @Test
    void aFailedHistoryAppendIsNeverReportedAsSuccess() {
        history = new BookingHistoryRepository() {
            @Override
            public BookingEvent append(Long bookingId, BookingEventType type, Instant occurredAt,
                                       Booking before, Booking after) {
                throw new IllegalStateException("history store failure");
            }
        };
        wire();

        assertThatThrownBy(() -> service.create(request(3, "2027-11-01", "2027-11-03", "Esi"), null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.update(1L, moveTo(stored(1L), 3)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.delete(2L)).isInstanceOf(IllegalStateException.class);

        // Locks are released despite the failures.
        assertThat(List.of(1L, 2L, 3L)).allSatisfy(id -> assertThat(locks.lockFor(id).isLocked()).isFalse());
        // Documented limitation (API_DESIGN.md §7.5): no rollback, so the booking changes remain without history.
        assertThat(bookings.findByCabinId(3L)).hasSize(2);
        assertThat(bookings.findById(2L)).isEmpty();
    }

    @Test
    void aFailedHistoryAppendDoesNotRecordTheIdempotencyKey() {
        history = new BookingHistoryRepository() {
            @Override
            public BookingEvent append(Long bookingId, BookingEventType type, Instant occurredAt,
                                       Booking before, Booking after) {
                throw new IllegalStateException("history store failure");
            }
        };
        wire();

        assertThatThrownBy(() -> service.create(request(3, "2027-11-01", "2027-11-03", "Esi"), "key-1"))
                .isInstanceOf(IllegalStateException.class);

        // Had the key been recorded, a different request with it would be a 409 key-reuse conflict.
        assertThatThrownBy(() -> service.create(request(3, "2027-12-01", "2027-12-03", "Other"), "key-1"))
                .isInstanceOf(IllegalStateException.class);
    }
}
