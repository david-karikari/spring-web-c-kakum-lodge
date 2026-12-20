package com.kakum.lodge.service;

import com.kakum.lodge.support.Concurrently;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(30)
class CabinLockRegistryTest {

    private final CabinLockRegistry registry = new CabinLockRegistry();

    @Test
    void everyCallerGetsTheSameLockForACabin() {
        assertThat(registry.lockFor(1L)).isSameAs(registry.lockFor(1L));
        assertThat(registry.lockFor(1L)).isNotSameAs(registry.lockFor(2L));
    }

    @Test
    void holdsEveryRequestedLockWhileTheWorkRunsAndReleasesThemAfter() {
        boolean allHeld = registry.withLocks(List.of(3L, 1L, 2L, 1L), () ->
                registry.lockFor(1L).isHeldByCurrentThread()
                        && registry.lockFor(2L).isHeldByCurrentThread()
                        && registry.lockFor(3L).isHeldByCurrentThread());

        assertThat(allHeld).isTrue();
        assertThat(List.of(1L, 2L, 3L)).allSatisfy(id -> assertThat(registry.lockFor(id).isLocked()).isFalse());
    }

    @Test
    void releasesTheLocksWhenTheWorkThrows() {
        assertThatThrownBy(() -> registry.withLocks(List.of(1L, 2L), () -> {
            throw new IllegalStateException("boom");
        })).hasMessage("boom");

        assertThat(registry.lockFor(1L).isLocked()).isFalse();
        assertThat(registry.lockFor(2L).isLocked()).isFalse();
    }

    @Test
    void acquiresLocksInAscendingCabinOrderWhateverOrderTheyAreRequestedIn() throws Exception {
        ReentrantLock lockOne = registry.lockFor(1L);
        lockOne.lock();                                   // hold cabin 1 so the worker must wait for it
        try {
            CompletableFuture<Void> worker = CompletableFuture.runAsync(
                    () -> registry.withLocks(List.of(2L, 1L), () -> null));
            Concurrently.awaitQueuedOn(lockOne);

            // Ascending order means the worker asks for cabin 1 first, so it holds nothing while it waits.
            // Had it taken cabin 2 first (the requested order), cabin 2 would be locked now.
            assertThat(registry.lockFor(2L).isLocked()).isFalse();

            lockOne.unlock();
            worker.get(10, TimeUnit.SECONDS);
        } finally {
            if (lockOne.isHeldByCurrentThread()) {
                lockOne.unlock();
            }
        }
    }

    @Test
    void opposingMultiCabinRequestsDoNotDeadlock() throws Exception {
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            List<Long> order = i % 2 == 0 ? List.of(1L, 2L) : List.of(2L, 1L);
            tasks.add(() -> {
                for (int round = 0; round < 2_000; round++) {
                    registry.withLocks(order, () -> null);
                }
                return 0;
            });
        }

        assertThat(Concurrently.run(tasks)).allMatch(Concurrently.Outcome::succeeded);
    }

    @Test
    void writesToTheSameCabinAreMutuallyExclusive() throws Exception {
        int[] unsafeCounter = {0};                        // plain int: only the lock makes increments safe
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> {
                for (int round = 0; round < 10_000; round++) {
                    registry.withLock(1L, () -> unsafeCounter[0]++);
                }
                return 0;
            });
        }

        Concurrently.run(tasks);

        assertThat(unsafeCounter[0]).isEqualTo(80_000);
    }

    @Test
    void differentCabinsDoNotBlockEachOther() throws Exception {
        CountDownLatch holdingCabinOne = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> registry.withLock(1L, () -> {
            holdingCabinOne.countDown();
            awaitUninterruptibly(release);
            return null;
        }));
        try {
            assertThat(holdingCabinOne.await(10, TimeUnit.SECONDS)).isTrue();

            String result = CompletableFuture.supplyAsync(() -> registry.withLock(2L, () -> "cabin 2 done"))
                    .get(10, TimeUnit.SECONDS);

            assertThat(result).isEqualTo("cabin 2 done");
        } finally {
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("latch not released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
