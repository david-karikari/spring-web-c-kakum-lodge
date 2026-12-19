package com.kakum.lodge.dto;

import java.math.BigDecimal;

public record CabinResponse(Long id, String name, int sleeps, BigDecimal nightlyRate) {
}
