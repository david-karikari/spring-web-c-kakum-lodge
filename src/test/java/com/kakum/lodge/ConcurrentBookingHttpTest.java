package com.kakum.lodge;

import com.kakum.lodge.support.Concurrently;
import com.kakum.lodge.support.Concurrently.Outcome;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end concurrency over a real HTTP port (embedded Tomcat, real request threads), using Rest Assured (D11).
 * Each repetition uses its own dates, so repetitions are independent of each other and of execution order.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Timeout(60)
class ConcurrentBookingHttpTest {

    private static final int CLIENTS = 12;

    @LocalServerPort
    private int port;

    private static String booking(long cabinId, LocalDate checkIn, LocalDate checkOut, String guestName) {
        return """
                {"cabinId":%d,"checkIn":"%s","checkOut":"%s","guests":2,"guestName":"%s","phone":"0244000111"}"""
                .formatted(cabinId, checkIn, checkOut, guestName);
    }

    private Response post(String body, String idempotencyKey) {
        var request = given().port(port).contentType(ContentType.JSON).body(body);
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        return request.post("/api/bookings");
    }

    private List<String> checkInsForCabin(long cabinId) {
        return given().port(port).queryParam("cabinId", cabinId).get("/api/bookings")
                .jsonPath().getList("checkIn", String.class);
    }

    @RepeatedTest(10)
    void onlyOneOfManySimultaneousOverlappingRequestsSucceeds(RepetitionInfo repetition) throws Exception {
        LocalDate checkIn = LocalDate.parse("2028-01-01").plusDays(repetition.getCurrentRepetition() * 10L);
        List<Callable<Response>> clients = new ArrayList<>();
        for (int i = 0; i < CLIENTS; i++) {
            String body = booking(3, checkIn, checkIn.plusDays(2 + i % 3), "Client " + i);
            clients.add(() -> post(body, null));
        }

        List<Outcome<Response>> outcomes = Concurrently.run(clients);

        assertThat(outcomes).allMatch(Outcome::succeeded);
        List<Integer> statuses = outcomes.stream().map(o -> o.value().statusCode()).toList();
        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(CLIENTS - 1);
        assertThat(checkInsForCabin(3)).filteredOn(checkIn.toString()::equals).hasSize(1);
    }

    @RepeatedTest(10)
    void simultaneousRetriesWithOneIdempotencyKeyCreateOneBooking(RepetitionInfo repetition) throws Exception {
        LocalDate checkIn = LocalDate.parse("2029-01-01").plusDays(repetition.getCurrentRepetition() * 10L);
        String body = booking(2, checkIn, checkIn.plusDays(3), "Retrying Client");
        String key = UUID.randomUUID().toString();
        List<Callable<Response>> retries = new ArrayList<>();
        for (int i = 0; i < CLIENTS; i++) {
            retries.add(() -> post(body, key));
        }

        List<Outcome<Response>> outcomes = Concurrently.run(retries);

        assertThat(outcomes).allMatch(Outcome::succeeded);
        List<Response> responses = outcomes.stream().map(Outcome::value).toList();
        assertThat(responses).allSatisfy(r -> assertThat(r.statusCode()).isEqualTo(201));
        assertThat(responses).extracting(r -> r.jsonPath().getLong("id")).containsOnly(responses.getFirst().jsonPath().getLong("id"));
        assertThat(responses).extracting(r -> r.header("Location")).containsOnly(responses.getFirst().header("Location"));
        assertThat(responses).filteredOn(r -> r.header("Idempotent-Replayed") == null).hasSize(1);
        assertThat(checkInsForCabin(2)).filteredOn(checkIn.toString()::equals).hasSize(1);
    }
}
