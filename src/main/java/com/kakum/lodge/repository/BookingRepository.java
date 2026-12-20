package com.kakum.lodge.repository;

import com.kakum.lodge.model.Booking;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Repository
public class BookingRepository {

    private final Map<Long, Booking> store = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    public BookingRepository() {
        // Seed prices are the agreed totals at the seeded cabins' rates (BookingPriceCalculatorTest checks them):
        // booking 1 = 3 nights x 900.00 (Riverside), booking 2 = 2 nights x 650.00 (Canopy).
        save(new Booking(null, 2L, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 23), 3, "Efua Sarpong", "0246677889",
                new BigDecimal("2700.00")));
        save(new Booking(null, 1L, LocalDate.of(2026, 12, 27), LocalDate.of(2026, 12, 29), 2, "Kwame Owusu", "0201234567",
                new BigDecimal("1300.00")));
    }

    public List<Booking> findAll() {
        return store.values().stream().sorted(Comparator.comparing(Booking::getId)).toList();
    }

    public List<Booking> findByCabinId(Long cabinId) {
        return findAll().stream().filter(b -> b.getCabinId().equals(cabinId)).toList();
    }

    public Optional<Booking> findById(Long id) { return Optional.ofNullable(store.get(id)); }

    public Booking save(Booking b) {
        Booking saved = b.getId() != null ? b : b.withId(sequence.incrementAndGet());
        store.put(saved.getId(), saved);
        return saved;
    }

    public void deleteById(Long id) { store.remove(id); }
}
