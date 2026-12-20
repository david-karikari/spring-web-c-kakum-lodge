package com.kakum.lodge;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Retry-safe creation with the optional Idempotency-Key header (D2). */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class BookingIdempotencyApiTest {

    /** A fresh client-generated key per test, as real clients create one per logical booking attempt. */
    private final String idempotencyKey = UUID.randomUUID().toString();

    private static final String BODY = """
            {"cabinId":3,"checkIn":"2027-01-08","checkOut":"2027-01-11","guests":5,
             "guestName":"Nana Asante","phone":"0277001122"}
            """;

    @Autowired
    private MockMvc mockMvc;

    private ResultActions postWithKey(String key, String body) throws Exception {
        return mockMvc.perform(post("/api/bookings").header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions postWithoutKey(String body) throws Exception {
        return mockMvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void firstRequestWithAKeyCreatesNormally() throws Exception {
        postWithKey(idempotencyKey, BODY)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", endsWith("/api/bookings/3")))
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
    }

    @Test
    void aRetryReplaysTheOriginalResponseWithoutCreatingAgain() throws Exception {
        MvcResult first = postWithKey(idempotencyKey, BODY).andExpect(status().isCreated()).andReturn();

        MvcResult retry = postWithKey(idempotencyKey, BODY)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn();

        assertThat(retry.getResponse().getHeader("Location")).isEqualTo(first.getResponse().getHeader("Location"));
        assertThat(retry.getResponse().getContentAsString()).isEqualTo(first.getResponse().getContentAsString());
        mockMvc.perform(get("/api/bookings").param("cabinId", "3")).andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void jsonFormattingDifferencesStillCountAsTheSameRequest() throws Exception {
        postWithKey(idempotencyKey, BODY).andExpect(status().isCreated());

        String reordered = """
                {"phone":"0277001122","guestName":"Nana Asante","guests":5,
                   "checkOut":"2027-01-11","checkIn":"2027-01-08","cabinId":3}""";
        postWithKey(idempotencyKey, reordered).andExpect(header().string("Idempotent-Replayed", "true"));
    }

    @Test
    void reusingAKeyWithADifferentPayloadIsAConflict() throws Exception {
        postWithKey(idempotencyKey, BODY).andExpect(status().isCreated());

        postWithKey(idempotencyKey, BODY.replace("Nana Asante", "Kofi Asante"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("Idempotency-Key has already been used with a different request"));
        mockMvc.perform(get("/api/bookings")).andExpect(jsonPath("$.length()").value(3));
    }

    @Test
    void aFailedFirstAttemptDoesNotReserveTheKey() throws Exception {
        postWithKey(idempotencyKey, BODY.replace("\"cabinId\":3", "\"cabinId\":99")).andExpect(status().isNotFound());

        postWithKey(idempotencyKey, BODY)
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
    }

    @Test
    void withoutAKeyARetryIsRejectedAsAnOverlapRatherThanDuplicated() throws Exception {
        postWithoutKey(BODY).andExpect(status().isCreated());

        postWithoutKey(BODY).andExpect(status().isConflict());
        mockMvc.perform(get("/api/bookings").param("cabinId", "3")).andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void rejectsABlankKey() throws Exception {
        postWithKey("   ", BODY)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Idempotency-Key must be 1 to 255 characters and not blank"));
        mockMvc.perform(get("/api/bookings")).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void rejectsAnEmptyKey() throws Exception {
        postWithKey("", BODY).andExpect(status().isBadRequest());
    }

    @Test
    void rejectsAKeyLongerThan255Characters() throws Exception {
        postWithKey("k".repeat(256), BODY).andExpect(status().isBadRequest());
    }

    @Test
    void acceptsAKeyOfExactly255Characters() throws Exception {
        postWithKey("k".repeat(255), BODY).andExpect(status().isCreated());
    }
}
