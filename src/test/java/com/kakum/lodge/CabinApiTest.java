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

// The current contract for cabins. These tests must stay green.
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class CabinApiTest {

    @Autowired
    private MockMvc mockMvc;

    private static final String BODY = "{\"name\":\"Treetop\",\"sleeps\":2,\"nightlyRate\":800.00}";

    @Test
    void listsCabins() throws Exception {
        mockMvc.perform(get("/api/cabins"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].name").value("Canopy"));
    }

    @Test
    void createsACabin() throws Exception {
        mockMvc.perform(post("/api/cabins").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", endsWith("/api/cabins/4")))
                .andExpect(jsonPath("$.sleeps").value(2));
    }

    @Test
    void updatesACabin() throws Exception {
        mockMvc.perform(put("/api/cabins/3").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(3))
                .andExpect(jsonPath("$.name").value("Treetop"));
    }

    @Test
    void deletesACabin() throws Exception {
        mockMvc.perform(delete("/api/cabins/3")).andExpect(status().isNoContent());
        mockMvc.perform(get("/api/cabins/3")).andExpect(status().isNotFound());
    }

    @Test
    void rejectsAnInvalidCabin() throws Exception {
        mockMvc.perform(post("/api/cabins").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"sleeps\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.name").exists())
                .andExpect(jsonPath("$.fields.nightlyRate").exists());
    }
}
