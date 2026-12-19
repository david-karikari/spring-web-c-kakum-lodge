package com.kakum.lodge.dto;

import java.time.LocalDate;

public record BookingResponse(Long id, Long cabinId, LocalDate checkIn, LocalDate checkOut,
                              int guests, String guestName, String phone) {
}
