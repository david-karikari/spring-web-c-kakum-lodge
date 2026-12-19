package com.kakum.lodge;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// The current contract for bookings. These tests must stay green.
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class BookingApiTest {

    @Autowired
    private MockMvc mockMvc;

    private static final String BODY = """
            {"cabinId":3,"checkIn":"2027-01-08","checkOut":"2027-01-11","guests":5,
             "guestName":"Nana Asante","phone":"0277001122"}
            """;

    @Test
    void listsBookings() throws Exception {
        mockMvc.perform(get("/api/bookings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void listsBookingsForACabin() throws Exception {
        mockMvc.perform(get("/api/bookings").param("cabinId", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].guestName").value("Efua Sarpong"));
    }

    @Test
    void createsABooking() throws Exception {
        mockMvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", endsWith("/api/bookings/3")))
                .andExpect(jsonPath("$.cabinId").value(3))
                .andExpect(jsonPath("$.checkIn").value("2027-01-08"));
    }

    @Test
    void getsABooking() throws Exception {
        mockMvc.perform(get("/api/bookings/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.guestName").value("Efua Sarpong"));
    }

    @Test
    void updatesABooking() throws Exception {
        mockMvc.perform(put("/api/bookings/2").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(2))
                .andExpect(jsonPath("$.guests").value(5));
    }

    @Test
    void deletesABooking() throws Exception {
        mockMvc.perform(delete("/api/bookings/1")).andExpect(status().isNoContent());
        mockMvc.perform(get("/api/bookings/1")).andExpect(status().isNotFound());
    }

    @Test
    void refusesABookingForAnUnknownCabin() throws Exception {
        mockMvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.replace("\"cabinId\":3", "\"cabinId\":99")))
                .andExpect(status().isNotFound());
    }

    @Test
    void refusesACheckOutThatIsNotAfterCheckIn() throws Exception {
        mockMvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.replace("2027-01-11", "2027-01-08")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsAnInvalidBooking() throws Exception {
        mockMvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cabinId\":3,\"guests\":0,\"guestName\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.checkIn").exists())
                .andExpect(jsonPath("$.fields.guests").exists());
    }
}
