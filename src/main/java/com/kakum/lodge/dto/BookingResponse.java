package com.kakum.lodge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;

public record BookingResponse(Long id, Long cabinId, LocalDate checkIn, LocalDate checkOut,
                              int guests, String guestName, String phone,
                              @Schema(description = "Nights in the stay: check-out minus check-in", example = "3")
                              int nights,
                              @Schema(description = "Price agreed for the whole stay, fixed when booked or when the "
                                      + "cabin or dates last changed; later cabin rate changes do not affect it",
                                      example = "2700.00")
                              BigDecimal totalPrice) {
}
