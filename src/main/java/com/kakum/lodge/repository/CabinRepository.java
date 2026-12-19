package com.kakum.lodge.repository;

import com.kakum.lodge.model.Cabin;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Repository
public class CabinRepository {

    private final Map<Long, Cabin> store = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    public CabinRepository() {
        save(new Cabin(null, "Canopy", 2, new BigDecimal("650.00")));
        save(new Cabin(null, "Riverside", 4, new BigDecimal("900.00")));
        save(new Cabin(null, "Forest Family", 6, new BigDecimal("1200.00")));
    }

    public List<Cabin> findAll() {
        return store.values().stream().sorted(Comparator.comparing(Cabin::getId)).toList();
    }

    public Optional<Cabin> findById(Long id) { return Optional.ofNullable(store.get(id)); }

    public boolean existsById(Long id) { return store.containsKey(id); }

    public Cabin save(Cabin c) {
        Long id = c.getId() != null ? c.getId() : sequence.incrementAndGet();
        Cabin saved = new Cabin(id, c.getName(), c.getSleeps(), c.getNightlyRate());
        store.put(id, saved);
        return saved;
    }

    public void deleteById(Long id) { store.remove(id); }
}
