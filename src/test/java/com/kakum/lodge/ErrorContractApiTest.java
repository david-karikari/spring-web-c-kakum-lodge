package com.kakum.lodge;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * The error contract: every application error uses ApiError {timestamp, status, error, message, fields},
 * plus regression checks for existing 400/404 behaviour the original tests do not cover.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ErrorContractApiTest {

    private static final String VALID_BOOKING = """
            {"cabinId":3,"checkIn":"2027-01-08","checkOut":"2027-01-11","guests":2,
             "guestName":"Nana Asante","phone":"0277001122"}
            """;

    @Autowired
    private MockMvc mockMvc;

    private static ResultMatcher apiError(int status, String message) {
        return result -> {
            status().is(status).match(result);
            jsonPath("$.timestamp").exists().match(result);
            jsonPath("$.status").value(status).match(result);
            jsonPath("$.error").exists().match(result);
            jsonPath("$.message").value(message).match(result);
            jsonPath("$.fields").isMap().match(result);
        };
    }

    private ResultActions postBooking(String json) throws Exception {
        return mockMvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void malformedJsonIsABadRequestWithTheStandardBody() throws Exception {
        postBooking("{bad json").andExpect(apiError(400, "Malformed request body"));
    }

    @Test
    void aMissingBodyIsABadRequestWithTheStandardBody() throws Exception {
        mockMvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON))
                .andExpect(apiError(400, "Malformed request body"));
    }

    @Test
    void anUnparseableDateIsABadRequestWithTheStandardBody() throws Exception {
        postBooking(VALID_BOOKING.replace("2027-01-08", "08-01-2027"))
                .andExpect(apiError(400, "Malformed request body"));
    }

    @Test
    void aNonNumericPathIdIsABadRequestWithTheStandardBody() throws Exception {
        mockMvc.perform(get("/api/bookings/abc"))
                .andExpect(apiError(400, "Invalid value 'abc' for parameter 'id'"));
    }

    @Test
    void aNonNumericQueryParameterIsABadRequestWithTheStandardBody() throws Exception {
        mockMvc.perform(get("/api/bookings").param("cabinId", "two"))
                .andExpect(apiError(400, "Invalid value 'two' for parameter 'cabinId'"));
    }

    @Test
    void fieldValidationStillReportsEachField() throws Exception {
        postBooking("{\"cabinId\":3,\"checkIn\":\"2027-01-08\",\"checkOut\":\"2027-01-11\",\"guests\":0,"
                + "\"guestName\":\"\",\"phone\":\"0277001122\"}")
                .andExpect(apiError(400, "Invalid request"))
                .andExpect(jsonPath("$.fields.guests").exists())
                .andExpect(jsonPath("$.fields.guestName").exists());
    }

    @Test
    void invalidDatesUseTheStandardBody() throws Exception {
        postBooking(VALID_BOOKING.replace("2027-01-11", "2027-01-07"))
                .andExpect(apiError(400, "Check-out must be after check-in"));
    }

    @Test
    void unknownCabinUsesTheStandardBody() throws Exception {
        postBooking(VALID_BOOKING.replace("\"cabinId\":3", "\"cabinId\":99"))
                .andExpect(apiError(404, "Cabin 99 not found"));
    }

    @Test
    void unknownBookingIsNotFoundForEveryOperation() throws Exception {
        mockMvc.perform(get("/api/bookings/99")).andExpect(apiError(404, "Booking 99 not found"));
        mockMvc.perform(put("/api/bookings/99").contentType(MediaType.APPLICATION_JSON).content(VALID_BOOKING))
                .andExpect(apiError(404, "Booking 99 not found"));
        mockMvc.perform(delete("/api/bookings/99")).andExpect(apiError(404, "Booking 99 not found"));
    }

    @Test
    void unknownCabinIsNotFoundForEveryOperation() throws Exception {
        String cabin = "{\"name\":\"Treetop\",\"sleeps\":2,\"nightlyRate\":800.00}";
        mockMvc.perform(get("/api/cabins/99")).andExpect(apiError(404, "Cabin 99 not found"));
        mockMvc.perform(put("/api/cabins/99").contentType(MediaType.APPLICATION_JSON).content(cabin))
                .andExpect(apiError(404, "Cabin 99 not found"));
        mockMvc.perform(delete("/api/cabins/99")).andExpect(apiError(404, "Cabin 99 not found"));
    }

    @Test
    void existingCabinCanStillBeFetched() throws Exception {
        mockMvc.perform(get("/api/cabins/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Canopy"))
                .andExpect(jsonPath("$.nightlyRate").value(650.00));
    }

    @Test
    void filteringByAnUnknownCabinStillReturnsAnEmptyList() throws Exception {
        mockMvc.perform(get("/api/bookings").param("cabinId", "99"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void unsupportedMethodsKeepTheDefault405() throws Exception {
        mockMvc.perform(patch("/api/bookings/1")).andExpect(status().isMethodNotAllowed());
    }
}
