package com.kakum.lodge.service;

import com.kakum.lodge.dto.CabinRequest;
import com.kakum.lodge.dto.CabinResponse;
import com.kakum.lodge.exception.NotFoundException;
import com.kakum.lodge.model.Cabin;
import com.kakum.lodge.repository.CabinRepository;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class CabinService {

    private final CabinRepository cabins;

    public CabinService(CabinRepository cabins) { this.cabins = cabins; }

    public List<CabinResponse> list() { return cabins.findAll().stream().map(CabinService::toResponse).toList(); }

    public CabinResponse get(Long id) { return toResponse(find(id)); }

    public CabinResponse create(CabinRequest r) {
        return toResponse(cabins.save(new Cabin(null, r.name(), r.sleeps(), r.nightlyRate())));
    }

    public CabinResponse update(Long id, CabinRequest r) {
        find(id);
        return toResponse(cabins.save(new Cabin(id, r.name(), r.sleeps(), r.nightlyRate())));
    }

    public void delete(Long id) {
        find(id);
        cabins.deleteById(id);
    }

    private Cabin find(Long id) {
        return cabins.findById(id).orElseThrow(() -> new NotFoundException("Cabin " + id + " not found"));
    }

    static CabinResponse toResponse(Cabin c) {
        return new CabinResponse(c.getId(), c.getName(), c.getSleeps(), c.getNightlyRate());
    }
}
