# Kakum Lodge: Cabins API

Starter repository for the **Spring Web Fundamentals** applied lab. Read the lab
brief alongside this repository; it explains the business, what you must deliver,
and how your work is assessed.

## What this is

The working, layered Spring Boot API (Spring Boot 4.1, JDK 21) that Kakum Lodge's front
desk uses today to list cabins and manage bookings: controller, service and repository
layers, request and response DTOs with validation, and a global error handler. It stores
data in memory.

## Running it

Needs JDK 21 and Maven.

```bash
mvn spring-boot:run      # starts the API on http://localhost:8080
mvn test                 # runs the existing tests
```

The API description is at `http://localhost:8080/swagger-ui.html`.

## The endpoints today

| Method | Path | What it does |
| --- | --- | --- |
| GET | `/api/cabins` | List the cabins |
| GET | `/api/cabins/{id}` | Fetch one cabin |
| POST | `/api/cabins` | Add a cabin |
| PUT | `/api/cabins/{id}` | Change a cabin |
| DELETE | `/api/cabins/{id}` | Remove a cabin |
| GET | `/api/bookings` | List bookings (optional `?cabinId=`) |
| GET | `/api/bookings/{id}` | Fetch one booking |
| POST | `/api/bookings` | Make a booking (optional `Idempotency-Key` header makes retries safe) |
| PUT | `/api/bookings/{id}` | Change a booking |
| DELETE | `/api/bookings/{id}` | Cancel a booking |
| GET | `/api/bookings/{id}/history` | A booking's change history, including after cancellation |

Overlapping bookings for the same cabin are refused with `409 Conflict`; a stay may start on the
day another ends. See [`docs/API_DESIGN.md`](docs/API_DESIGN.md) for the full contract.

The front desk depends on these endpoints, and the existing tests describe how they
behave today. Both must still hold when you are done.

## What to hand in

See the lab brief. You will talk through your work in a live review.
