package com.kakum.lodge.service;

import com.kakum.lodge.dto.BookingRequest;
import com.kakum.lodge.dto.BookingResponse;
import com.kakum.lodge.exception.BadRequestException;
import com.kakum.lodge.exception.ConflictException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Remembers the result of each successful booking creation by its client-supplied {@code Idempotency-Key},
 * so a retried request gets the original answer instead of creating a second booking.
 *
 * <ul>
 *   <li>Same key, same request (record equality): the stored result is replayed; nothing is created.</li>
 *   <li>Same key, different request: 409 Conflict.</li>
 *   <li>A failed creation is not remembered, so the client may retry with the same key.</li>
 *   <li>Requests with the same key are serialised on that key's entry, so concurrent retries cannot both create.</li>
 *   <li>Entries expire after the TTL (default 24 h). Expiry is checked when a key is used again.</li>
 * </ul>
 *
 * <p>Held in memory: keys are lost on restart and are not shared between application instances.
 * Keys that are never reused stay in memory until restart (accepted limitation, D6).
 */
@Component
public class IdempotencyRegistry {

    static final int MAX_KEY_LENGTH = 255;

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Duration ttl;

    public IdempotencyRegistry(Clock clock, @Value("${lodge.idempotency.ttl:PT24H}") Duration ttl) {
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("lodge.idempotency.ttl must be positive");
        }
        this.clock = clock;
        this.ttl = ttl;
    }

    /**
     * Runs {@code create} at most once per key (within the TTL) and returns its result, or replays the
     * stored result for a repeated request.
     */
    public CreateBookingResult createOnce(String key, BookingRequest request, Supplier<BookingResponse> create) {
        requireValidKey(key);
        Entry entry = entries.computeIfAbsent(key, k -> new Entry());   // same Entry for every request with this key
        synchronized (entry) {
            if (entry.hasExpired(clock.instant(), ttl)) {
                entry.forget();
            }
            if (entry.isRecorded()) {
                return entry.replay(request);
            }
            BookingResponse created = create.get();                     // if this throws, nothing is recorded
            entry.record(request, created, clock.instant());
            return new CreateBookingResult(created, false);
        }
    }

    static void requireValidKey(String key) {
        if (key.isBlank() || key.length() > MAX_KEY_LENGTH) {
            throw new BadRequestException("Idempotency-Key must be 1 to " + MAX_KEY_LENGTH + " characters and not blank");
        }
    }

    /** The remembered outcome for one key. All fields are guarded by the entry's monitor. */
    private static final class Entry {
        private BookingRequest request;
        private BookingResponse response;
        private Instant recordedAt;

        boolean isRecorded() {
            return response != null;
        }

        boolean hasExpired(Instant now, Duration ttl) {
            return isRecorded() && !now.isBefore(recordedAt.plus(ttl));
        }

        void record(BookingRequest request, BookingResponse response, Instant at) {
            this.request = request;
            this.response = response;
            this.recordedAt = at;
        }

        void forget() {
            record(null, null, null);
        }

        CreateBookingResult replay(BookingRequest repeated) {
            if (!request.equals(repeated)) {
                throw new ConflictException("Idempotency-Key has already been used with a different request");
            }
            return new CreateBookingResult(response, true);
        }
    }
}
