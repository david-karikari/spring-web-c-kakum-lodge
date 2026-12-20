package com.kakum.lodge;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** The generated OpenAPI document describes the real contract (statuses, header, history, price fields). */
@SpringBootTest
@AutoConfigureMockMvc
class OpenApiDocumentationTest {

    private static final String BOOKINGS = "$.paths['/api/bookings']";
    private static final String BOOKING = "$.paths['/api/bookings/{id}']";
    private static final String CABINS = "$.paths['/api/cabins']";
    private static final String CABIN = "$.paths['/api/cabins/{id}']";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void documentsTheBookingContract() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("Kakum Lodge Cabins API"))
                // creation: 201 with Location and Idempotent-Replayed, optional Idempotency-Key, 409
                .andExpect(jsonPath(BOOKINGS + ".post.responses['201'].headers.Location").exists())
                .andExpect(jsonPath(BOOKINGS + ".post.responses['201'].headers.Idempotent-Replayed").exists())
                .andExpect(jsonPath(BOOKINGS + ".post.responses['409']").exists())
                .andExpect(jsonPath(BOOKINGS + ".post.parameters[?(@.name == 'Idempotency-Key')].in", hasItem("header")))
                .andExpect(jsonPath(BOOKINGS + ".post.parameters[?(@.name == 'Idempotency-Key')].required", hasItem(false)))
                .andExpect(jsonPath(BOOKINGS + ".post.parameters[?(@.name == 'Idempotency-Key')].schema.maxLength", hasItem(255)))
                // update and cancel
                .andExpect(jsonPath(BOOKING + ".put.responses['409']").exists())
                .andExpect(jsonPath(BOOKING + ".delete.responses['204']").exists())
                // history endpoint
                .andExpect(jsonPath("$.paths['/api/bookings/{id}/history'].get.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/api/bookings/{id}/history'].get.responses['404']").exists())
                // schemas
                .andExpect(jsonPath("$.components.schemas.BookingResponse.properties.nights").exists())
                .andExpect(jsonPath("$.components.schemas.BookingResponse.properties.totalPrice").exists())
                .andExpect(jsonPath("$.components.schemas.BookingEventResponse.properties.before").exists())
                .andExpect(jsonPath("$.components.schemas.ApiError.properties.fields").exists());
    }

    @Test
    void documentsTheRealCabinStatusCodes() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(jsonPath(CABINS + ".post.responses['201']").exists())
                .andExpect(jsonPath(CABIN + ".delete.responses['204']").exists())
                .andExpect(jsonPath(CABIN + ".get.responses['404']").exists());
    }
}
