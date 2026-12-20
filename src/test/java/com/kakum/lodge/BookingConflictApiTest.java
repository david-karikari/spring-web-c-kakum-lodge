package com.kakum.lodge;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Overlap prevention over HTTP. Seed data: booking 1 = cabin 2, 2026-12-20 → 2026-12-23 (Efua Sarpong);
 * booking 2 = cabin 1, 2026-12-27 → 2026-12-29.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class BookingConflictApiTest {

    @Autowired
    private MockMvc mockMvc;

    private static String body(long cabinId, String checkIn, String checkOut) {
        return """
                {"cabinId":%d,"checkIn":"%s","checkOut":"%s","guests":2,
                 "guestName":"Ama Mensah","phone":"0244000111"}
                """.formatted(cabinId, checkIn, checkOut);
    }

    private ResultActions postBooking(String json) throws Exception {
        return mockMvc.perform(post("/api/bookings")
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions putBooking(long id, String json) throws Exception {
        return mockMvc.perform(put("/api/bookings/" + id)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void rejectsAnOverlappingBookingWithAConsistentConflictError() throws Exception {
        postBooking(body(2, "2026-12-21", "2026-12-22"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.message").value("Cabin 2 is already booked from 2026-12-20 to 2026-12-23"))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.fields").isEmpty());

        mockMvc.perform(get("/api/bookings").param("cabinId", "2")).andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void conflictMessageDoesNotRevealTheOtherGuest() throws Exception {
        postBooking(body(2, "2026-12-18", "2026-12-26"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", not(containsString("Efua"))))
                .andExpect(jsonPath("$.message", not(containsString("0246677889"))));
    }

    @Test
    void allowsBookingsThatStartOnTheCheckOutDay() throws Exception {
        postBooking(body(2, "2026-12-23", "2026-12-25")).andExpect(status().isCreated());
    }

    @Test
    void allowsBookingsThatEndOnTheCheckInDay() throws Exception {
        postBooking(body(2, "2026-12-17", "2026-12-20")).andExpect(status().isCreated());
    }

    @Test
    void allowsTheSameDatesInADifferentCabin() throws Exception {
        postBooking(body(3, "2026-12-20", "2026-12-23")).andExpect(status().isCreated());
    }

    @Test
    void dateRuleIsCheckedBeforeTheOverlapRule() throws Exception {
        postBooking(body(2, "2026-12-21", "2026-12-21")).andExpect(status().isBadRequest());
    }

    @Test
    void anUpdateDoesNotConflictWithItself() throws Exception {
        putBooking(1, body(2, "2026-12-20", "2026-12-24"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checkOut").value("2026-12-24"));
    }

    @Test
    void anOverlappingUpdateIsRejectedAndLeavesTheBookingUnchanged() throws Exception {
        postBooking(body(2, "2026-12-23", "2026-12-25")).andExpect(status().isCreated()); // becomes booking 3

        putBooking(3, body(2, "2026-12-22", "2026-12-25")).andExpect(status().isConflict());

        mockMvc.perform(get("/api/bookings/3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checkIn").value("2026-12-23"))
                .andExpect(jsonPath("$.checkOut").value("2026-12-25"));
    }

    @Test
    void movingABookingChecksTheTargetCabin() throws Exception {
        // Booking 1 (cabin 2) moved onto booking 2's nights in cabin 1.
        putBooking(1, body(1, "2026-12-28", "2026-12-30")).andExpect(status().isConflict());

        mockMvc.perform(get("/api/bookings/1")).andExpect(jsonPath("$.cabinId").value(2));
    }
}
