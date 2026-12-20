package com.kakum.lodge.controller;

import com.kakum.lodge.dto.BookingEventResponse;
import com.kakum.lodge.dto.BookingRequest;
import com.kakum.lodge.dto.BookingResponse;
import com.kakum.lodge.service.BookingService;
import com.kakum.lodge.service.CreateBookingResult;
import com.kakum.lodge.web.GlobalExceptionHandler.ApiError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/bookings")
@Tag(name = "Bookings", description = "Make, change and cancel cabin bookings, and read their history")
public class BookingController {

    static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    static final String IDEMPOTENT_REPLAYED_HEADER = "Idempotent-Replayed";

    private final BookingService service;

    public BookingController(BookingService service) { this.service = service; }

    @GetMapping
    @Operation(summary = "List active bookings", description = "Sorted by id. Cancelled bookings are not included.")
    @ApiResponse(responseCode = "200", description = "Active bookings, optionally for one cabin (unknown cabin: empty list)")
    @ApiResponse(responseCode = "400", description = "cabinId is not a number", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class)))
    public List<BookingResponse> list(@RequestParam(required = false) Long cabinId) {
        return service.list(cabinId);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Fetch one active booking")
    @ApiResponse(responseCode = "200", description = "The booking")
    @ApiResponse(responseCode = "400", description = "id is not a number", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "No active booking with this id (never existed or cancelled)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class)))
    public BookingResponse get(@PathVariable Long id) { return service.get(id); }

    @GetMapping("/{id}/history")
    @Operation(summary = "Read a booking's history",
            description = "Every create, update and cancellation, oldest first, with the booking before and after "
                    + "each change. Available for cancelled bookings. Seeded bookings start with an empty history.")
    @ApiResponse(responseCode = "200", description = "History events, oldest first (may be empty)",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    array = @ArraySchema(schema = @Schema(implementation = BookingEventResponse.class))))
    @ApiResponse(responseCode = "404", description = "No booking with this id has ever existed", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class)))
    public List<BookingEventResponse> history(@PathVariable Long id) { return service.history(id); }

    @PostMapping
    @Operation(summary = "Make a booking",
            description = "Stays are [checkIn, checkOut): a stay may begin on the day another ends. The total price "
                    + "is fixed from the cabin's nightly rate at booking time. Send an Idempotency-Key (e.g. a UUID) "
                    + "to make retries safe: repeating the same request with the same key returns the original "
                    + "201 response instead of booking again. Keys are kept in memory for 24 hours and are lost "
                    + "if the service restarts.")
    @ApiResponse(responseCode = "201", description = "Booking created, or the original result replayed",
            headers = {
                    @Header(name = "Location", description = "URI of the booking", schema = @Schema(type = "string")),
                    @Header(name = IDEMPOTENT_REPLAYED_HEADER,
                            description = "Present (value true) only when this is a replay of an earlier request",
                            schema = @Schema(type = "string", allowableValues = "true"))},
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = BookingResponse.class)))
    @ApiResponse(responseCode = "400", description = "Invalid fields, malformed JSON, check-out not after check-in, "
            + "or an Idempotency-Key that is blank or longer than 255 characters", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Cabin not found", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "The dates overlap another booking for the cabin, or the "
            + "Idempotency-Key was already used with a different request", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class)))
    public ResponseEntity<BookingResponse> create(
            @Valid @RequestBody BookingRequest request,
            @Parameter(name = IDEMPOTENCY_KEY_HEADER, in = ParameterIn.HEADER, required = false,
                    description = "Optional client-generated key (1-255 characters) identifying this booking "
                            + "attempt; reuse it only when retrying the same request.",
                    schema = @Schema(type = "string", minLength = 1, maxLength = 255))
            @RequestHeader(name = IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey) {
        CreateBookingResult result = service.create(request, idempotencyKey);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(result.booking().id()).toUri();
        ResponseEntity.BodyBuilder response = ResponseEntity.created(location);
        if (result.replayed()) {
            response.header(IDEMPOTENT_REPLAYED_HEADER, "true");
        }
        return response.body(result.booking());
    }

    @PutMapping("/{id}")
    @Operation(summary = "Change a booking",
            description = "Replaces the booking. Changing the cabin or dates re-prices the stay at the current rate; "
                    + "changing only guest details keeps the agreed price. A rejected change leaves the booking as it was.")
    @ApiResponse(responseCode = "200", description = "The updated booking")
    @ApiResponse(responseCode = "400", description = "Invalid fields, malformed JSON or check-out not after check-in",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Booking or cabin not found", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "The new dates overlap another booking for the target cabin",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class)))
    public BookingResponse update(@PathVariable Long id, @Valid @RequestBody BookingRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Cancel a booking",
            description = "Removes it from the active bookings; it stays visible in its history.")
    @ApiResponse(responseCode = "204", description = "Cancelled")
    @ApiResponse(responseCode = "404", description = "No active booking with this id", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class)))
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
