package com.kakum.lodge;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** GET /api/bookings/{id}/history and its coexistence with the existing booking endpoints. */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class BookingHistoryApiTest {

    private static final String BODY = """
            {"cabinId":3,"checkIn":"2027-01-08","checkOut":"2027-01-11","guests":5,
             "guestName":"Nana Asante","phone":"0277001122"}
            """;

    @Autowired
    private MockMvc mockMvc;

    private void createBooking3() throws Exception {
        mockMvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated());
    }

    @Test
    void recordsCreationUpdateAndCancellationInOrder() throws Exception {
        createBooking3();
        mockMvc.perform(put("/api/bookings/3").contentType(MediaType.APPLICATION_JSON)
                .content(BODY.replace("2027-01-11", "2027-01-12"))).andExpect(status().isOk());
        mockMvc.perform(delete("/api/bookings/3")).andExpect(status().isNoContent());

        mockMvc.perform(get("/api/bookings/3/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].type").value("CREATED"))
                .andExpect(jsonPath("$[0].bookingId").value(3))
                .andExpect(jsonPath("$[0].before").value(nullValue()))
                .andExpect(jsonPath("$[0].after.checkOut").value("2027-01-11"))
                .andExpect(jsonPath("$[0].after.totalPrice").value(3600.00))
                .andExpect(jsonPath("$[0].occurredAt").exists())
                .andExpect(jsonPath("$[1].type").value("UPDATED"))
                .andExpect(jsonPath("$[1].before.checkOut").value("2027-01-11"))
                .andExpect(jsonPath("$[1].after.checkOut").value("2027-01-12"))
                .andExpect(jsonPath("$[1].after.totalPrice").value(4800.00))
                .andExpect(jsonPath("$[2].type").value("CANCELLED"))
                .andExpect(jsonPath("$[2].before.checkOut").value("2027-01-12"))
                .andExpect(jsonPath("$[2].after").value(nullValue()));
    }

    @Test
    void aCancelledBookingIsGoneFromTheActiveEndpointsButKeepsItsHistory() throws Exception {
        createBooking3();
        mockMvc.perform(delete("/api/bookings/3")).andExpect(status().isNoContent());

        mockMvc.perform(get("/api/bookings/3")).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/bookings")).andExpect(jsonPath("$.length()").value(2));
        mockMvc.perform(get("/api/bookings").param("cabinId", "3")).andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/bookings/3/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void seededBookingsHaveAnEmptyHistory() throws Exception {
        mockMvc.perform(get("/api/bookings/1/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void aSeededBookingGainsHistoryWhenChanged() throws Exception {
        mockMvc.perform(delete("/api/bookings/1")).andExpect(status().isNoContent());

        mockMvc.perform(get("/api/bookings/1/history"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].type").value("CANCELLED"))
                .andExpect(jsonPath("$[0].before.guestName").value("Efua Sarpong"))
                .andExpect(jsonPath("$[0].before.totalPrice").value(2700.00));
    }

    @Test
    void anIdThatNeverExistedIsNotFound() throws Exception {
        mockMvc.perform(get("/api/bookings/99/history"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Booking 99 not found"));
    }

    @Test
    void failedOperationsRecordNothing() throws Exception {
        createBooking3();
        mockMvc.perform(put("/api/bookings/3").contentType(MediaType.APPLICATION_JSON)
                .content(BODY.replace("\"cabinId\":3", "\"cabinId\":1")
                        .replace("2027-01-08", "2026-12-27").replace("2027-01-11", "2026-12-29")))
                .andExpect(status().isConflict());
        mockMvc.perform(put("/api/bookings/3").contentType(MediaType.APPLICATION_JSON)
                .content(BODY.replace("2027-01-11", "2027-01-08")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/bookings/3/history"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].type").value("CREATED"));
    }

    @Test
    void anIdempotentReplayRecordsNoExtraEvent() throws Exception {
        String key = UUID.randomUUID().toString();
        for (int attempt = 0; attempt < 3; attempt++) {
            mockMvc.perform(post("/api/bookings").header("Idempotency-Key", key)
                    .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isCreated());
        }

        mockMvc.perform(get("/api/bookings/3/history")).andExpect(jsonPath("$.length()").value(1));
    }
}
