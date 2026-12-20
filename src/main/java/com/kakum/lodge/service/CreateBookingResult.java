package com.kakum.lodge.service;

import com.kakum.lodge.dto.BookingResponse;

/**
 * The outcome of a booking creation request.
 *
 * @param booking  the created booking as it was returned when it was first created
 * @param replayed true when this is a stored result returned again for a repeated Idempotency-Key
 */
public record CreateBookingResult(BookingResponse booking, boolean replayed) {
}
