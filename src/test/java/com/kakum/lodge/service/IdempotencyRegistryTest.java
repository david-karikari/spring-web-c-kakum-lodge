package com.kakum.lodge.service;

import com.kakum.lodge.dto.BookingRequest;
import com.kakum.lodge.dto.BookingResponse;
import com.kakum.lodge.exception.BadRequestException;
import com.kakum.lodge.exception.ConflictException;
import com.kakum.lodge.exception.NotFoundException;
import com.kakum.lodge.support.Concurrently;
import com.kakum.lodge.support.MutableClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(30)
class IdempotencyRegistryTest {

    private static final Duration TTL = Duration.ofHours(24);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-20T10:00:00Z"));
    private final IdempotencyRegistry registry = new IdempotencyRegistry(clock, TTL);
    private final AtomicInteger creations = new AtomicInteger();

    private static BookingRequest request(String guestName) {
        return new BookingRequest(3L, LocalDate.parse("2027-01-08"), LocalDate.parse("2027-01-11"), 2,
                guestName, "0277001122");
    }

    /** Stands in for the real creation: counts calls and returns a new booking id each time. */
    private BookingResponse create() {
        long id = 100 + creations.incrementAndGet();
        return new BookingResponse(id, 3L, LocalDate.parse("2027-01-08"), LocalDate.parse("2027-01-11"),
                2, "Nana Asante", "0277001122", 3, new BigDecimal("3600.00"));
    }

    @Test
    void firstUseOfAKeyCreates() {
        CreateBookingResult result = registry.createOnce("key-1", request("Nana Asante"), this::create);

        assertThat(result.replayed()).isFalse();
        assertThat(creations).hasValue(1);
    }

    @Test
    void repeatingTheSameRequestReplaysTheStoredResultWithoutCreating() {
        CreateBookingResult first = registry.createOnce("key-1", request("Nana Asante"), this::create);
        CreateBookingResult again = registry.createOnce("key-1", request("Nana Asante"), this::create);

        assertThat(again.replayed()).isTrue();
        assertThat(again.booking()).isEqualTo(first.booking());
        assertThat(creations).hasValue(1);
    }

    @Test
    void requestsAreComparedByValueNotByIdentity() {
        registry.createOnce("key-1", request("Nana Asante"), this::create);

        // A separately built but equal record (as a second HTTP request would produce) is a replay.
        assertThat(registry.createOnce("key-1", request("Nana Asante"), this::create).replayed()).isTrue();
    }

    @Test
    void reusingAKeyWithADifferentRequestIsAConflict() {
        registry.createOnce("key-1", request("Nana Asante"), this::create);

        assertThatThrownBy(() -> registry.createOnce("key-1", request("Someone Else"), this::create))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Idempotency-Key has already been used with a different request");
        assertThat(creations).hasValue(1);
    }

    @Test
    void aFailedCreationDoesNotReserveTheKey() {
        assertThatThrownBy(() -> registry.createOnce("key-1", request("Nana Asante"), () -> {
            throw new NotFoundException("Cabin 3 not found");
        })).isInstanceOf(NotFoundException.class);

        CreateBookingResult retry = registry.createOnce("key-1", request("Different Payload"), this::create);

        assertThat(retry.replayed()).isFalse();
        assertThat(creations).hasValue(1);
    }

    @Test
    void differentKeysAreIndependent() {
        registry.createOnce("key-1", request("Nana Asante"), this::create);
        registry.createOnce("key-2", request("Nana Asante"), this::create);

        assertThat(creations).hasValue(2);
    }

    @Test
    void aKeyIsRememberedUntilJustBeforeItsTtl() {
        registry.createOnce("key-1", request("Nana Asante"), this::create);
        clock.advance(TTL.minusSeconds(1));

        assertThat(registry.createOnce("key-1", request("Nana Asante"), this::create).replayed()).isTrue();
    }

    @Test
    void anExpiredKeyIsTreatedAsNew() {
        registry.createOnce("key-1", request("Nana Asante"), this::create);
        clock.advance(TTL);

        CreateBookingResult afterExpiry = registry.createOnce("key-1", request("Another Guest"), this::create);

        assertThat(afterExpiry.replayed()).isFalse();
        assertThat(creations).hasValue(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t"})
    void rejectsBlankKeys(String key) {
        assertThatThrownBy(() -> registry.createOnce(key, request("Nana Asante"), this::create))
                .isInstanceOf(BadRequestException.class);
        assertThat(creations).hasValue(0);
    }

    @Test
    void acceptsKeysUpTo255CharactersAndRejectsLongerOnes() {
        assertThat(registry.createOnce("k".repeat(255), request("Nana Asante"), this::create).replayed()).isFalse();

        assertThatThrownBy(() -> registry.createOnce("k".repeat(256), request("Nana Asante"), this::create))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void rejectsANonPositiveTtl() {
        assertThatThrownBy(() -> new IdempotencyRegistry(clock, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void concurrentRequestsWithTheSameKeyCreateOnlyOnce() throws Exception {
        List<Callable<CreateBookingResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            tasks.add(() -> registry.createOnce("shared-key", request("Nana Asante"), this::create));
        }

        List<Concurrently.Outcome<CreateBookingResult>> outcomes = Concurrently.run(tasks);

        assertThat(creations).hasValue(1);
        assertThat(outcomes).allMatch(Concurrently.Outcome::succeeded);
        assertThat(outcomes).extracting(o -> o.value().booking().id()).containsOnly(101L);
        assertThat(outcomes).filteredOn(o -> !o.value().replayed()).hasSize(1);
    }
}
