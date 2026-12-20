package com.kakum.lodge.service;

import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * One lock per cabin, so that "check the cabin's schedule, then write" runs as one step for that cabin
 * while other cabins proceed in parallel.
 *
 * <p>When several cabins are involved (moving a booking), locks are always taken in ascending cabin-id
 * order. Every caller agrees on that order, so two threads can never each hold a lock the other needs
 * (no deadlock). Locks are released in reverse order in a {@code finally} block, even when the work throws.
 *
 * <p>These locks exist only inside this JVM: two application instances would not coordinate.
 */
@Component
public class CabinLockRegistry {

    private final Map<Long, ReentrantLock> locks = new ConcurrentHashMap<>();

    public <T> T withLock(Long cabinId, Supplier<T> work) {
        return withLocks(List.of(cabinId), work);
    }

    public <T> T withLocks(Collection<Long> cabinIds, Supplier<T> work) {
        Deque<ReentrantLock> held = new ArrayDeque<>();
        try {
            for (Long cabinId : new TreeSet<>(cabinIds)) {      // ascending, duplicates removed
                ReentrantLock lock = lockFor(cabinId);
                lock.lock();
                held.push(lock);
            }
            return work.get();
        } finally {
            while (!held.isEmpty()) {
                held.pop().unlock();                             // most recently acquired first
            }
        }
    }

    /**
     * The lock for a cabin. {@code computeIfAbsent} is atomic, so every thread gets the same lock object.
     * Locks are never removed: callers only lock cabins that exist, so the map stays as small as the
     * set of cabins, and removing a lock safely would itself need coordination.
     */
    ReentrantLock lockFor(Long cabinId) {
        return locks.computeIfAbsent(cabinId, id -> new ReentrantLock());
    }
}
