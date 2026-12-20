package com.kakum.lodge;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Agreed-price capture. Seed rates: cabin 1 Canopy 650.00, cabin 2 Riverside 900.00, cabin 3 Forest Family 1200.00. */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class BookingPricingApiTest {

    @Autowired
    private MockMvc mockMvc;

    private static String booking(long cabinId, String checkIn, String checkOut, int guests, String phone) {
        return """
                {"cabinId":%d,"checkIn":"%s","checkOut":"%s","guests":%d,
                 "guestName":"Yaw Boateng","phone":"%s"}
                """.formatted(cabinId, checkIn, checkOut, guests, phone);
    }

    @Test
    void newBookingReportsNightsAndAgreedTotal() throws Exception {
        mockMvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(booking(3, "2027-02-01", "2027-02-04", 4, "0200000000")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.nights").value(3))
                .andExpect(jsonPath("$.totalPrice").value(3600.00));
    }

    @Test
    void seededBookingsCarryTheirAgreedPrices() throws Exception {
        mockMvc.perform(get("/api/bookings/1"))
                .andExpect(jsonPath("$.nights").value(3))
                .andExpect(jsonPath("$.totalPrice").value(2700.00));
        mockMvc.perform(get("/api/bookings/2"))
                .andExpect(jsonPath("$.nights").value(2))
                .andExpect(jsonPath("$.totalPrice").value(1300.00));
    }

    @Test
    void changingACabinRateDoesNotChangeExistingBookings() throws Exception {
        mockMvc.perform(put("/api/cabins/2").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Riverside\",\"sleeps\":4,\"nightlyRate\":1500.00}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/bookings/1")).andExpect(jsonPath("$.totalPrice").value(2700.00));
    }

    @Test
    void newBookingsUseTheRateCurrentWhenTheyAreMade() throws Exception {
        mockMvc.perform(put("/api/cabins/3").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Forest Family\",\"sleeps\":6,\"nightlyRate\":1000.00}"));

        mockMvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(booking(3, "2027-02-01", "2027-02-03", 4, "0200000000")))
                .andExpect(jsonPath("$.totalPrice").value(2000.00));
    }

    @Test
    void changingOnlyGuestDetailsKeepsTheAgreedPrice() throws Exception {
        // Raise the rate first: if the update wrongly re-priced, the total would change.
        mockMvc.perform(put("/api/cabins/2").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Riverside\",\"sleeps\":4,\"nightlyRate\":1500.00}"));

        mockMvc.perform(put("/api/bookings/1").contentType(MediaType.APPLICATION_JSON)
                        .content(booking(2, "2026-12-20", "2026-12-23", 2, "0599999999")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value("0599999999"))
                .andExpect(jsonPath("$.guests").value(2))
                .andExpect(jsonPath("$.totalPrice").value(2700.00));
    }

    @Test
    void changingTheDatesRepricesTheStay() throws Exception {
        mockMvc.perform(put("/api/bookings/1").contentType(MediaType.APPLICATION_JSON)
                        .content(booking(2, "2026-12-20", "2026-12-24", 3, "0246677889")))
                .andExpect(jsonPath("$.nights").value(4))
                .andExpect(jsonPath("$.totalPrice").value(3600.00));
    }

    @Test
    void movingToAnotherCabinRepricesAtThatCabinsRate() throws Exception {
        mockMvc.perform(put("/api/bookings/1").contentType(MediaType.APPLICATION_JSON)
                        .content(booking(3, "2026-12-20", "2026-12-23", 3, "0246677889")))
                .andExpect(jsonPath("$.cabinId").value(3))
                .andExpect(jsonPath("$.totalPrice").value(3600.00));
    }
}
