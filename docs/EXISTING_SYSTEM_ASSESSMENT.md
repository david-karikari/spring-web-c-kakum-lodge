# Existing System Assessment

**Project:** `spring-web-c-kakum-lodge` (Maven artifact `com.amalitech.training:cabins-api:1.0.0`)
**Phase:** 0 — Investigation and baseline. No application source code or tests were changed.
**Date:** 2026-12-19

Labels used throughout:

| Label | Meaning |
| --- | --- |
| **Confirmed fact** | Verified by reading the code and/or observed by running it. |
| **Confirmed defect** | Behaviour that is wrong against an existing, stated contract or intent. |
| **Missing feature** | Something the new booking requirements need that does not exist yet. Not a bug today. |
| **Potential risk** | A weakness that can cause problems under specific conditions (e.g. concurrency) but was not reproduced. |
| **Recommendation** | A suggestion for a later phase. Nothing was implemented. |

---

## 1. Executive Summary

The application is a small, cleanly layered Spring Boot 4.1.2 / Java 21 REST API with ten endpoints over two resources (cabins and bookings). It uses request/response DTOs (Java records) with Bean Validation, immutable domain classes, thread-safe in-memory repositories (`ConcurrentHashMap` + `AtomicLong`), a global exception handler with a consistent error body for *its own* exceptions, and 14 MockMvc integration tests that all pass on the original code.

The code is a sound starting point, but it is **not ready** for the new booking requirements:

- **No overlap detection** — the API accepted a booking that overlaps an existing one for the same cabin (observed: HTTP 201).
- **No duplicate-request protection** — two identical POSTs created two bookings (observed: ids 4 and 5).
- **No booking history** — updates overwrite and deletes hard-remove records (`BookingRepository.save` / `deleteById`).
- **No pricing on bookings** — a booking stores no price; the cabin has a single `nightlyRate`.
- **No 409 Conflict** handling exists.
- Every service mutation is a **check-then-act** sequence over separate repository calls; a thread-safe map does not make these sequences atomic.

Two existing behaviours look like genuine gaps: deleting a cabin leaves orphaned bookings pointing at it, and framework-generated errors (malformed JSON, type mismatches, 405) use a different JSON shape from the application's own errors.

---

## 2. Technology Stack

### 2.1 Declared in `pom.xml`

| Item | Value | Purpose |
| --- | --- | --- |
| Parent | `spring-boot-starter-parent` **4.1.2** | Dependency and plugin version management |
| Java | `java.version` **21** | Compile target |
| `spring-boot-starter-webmvc` | managed | Spring MVC, embedded Tomcat, Jackson JSON (Boot 4 renamed the old `-web` starter) |
| `spring-boot-starter-validation` | managed | Jakarta Bean Validation (Hibernate Validator) for `@Valid`, `@NotNull`, etc. |
| `springdoc-openapi-starter-webmvc-ui` | **3.1.1** (pinned) | Generates the OpenAPI document at runtime and serves Swagger UI |
| `spring-boot-starter-test` (test) | managed | JUnit 5, AssertJ, Hamcrest, Mockito, Spring Test |
| `spring-boot-starter-webmvc-test` (test) | managed | `@AutoConfigureMockMvc` (Boot 4 package `org.springframework.boot.webmvc.test.autoconfigure`) |
| `rest-assured` (test) | **6.0.1** (pinned) | HTTP testing library — **declared but not used** by any test (no import found in `src/`) |
| `spring-boot-maven-plugin` | managed | `mvn spring-boot:run`, executable jar |

No persistence library (JPA, JDBC, database driver) is present. Storage is in memory only.

### 2.2 Configuration — `src/main/resources/application.properties`

```properties
spring.application.name=cabins-api
server.port=8080
springdoc.swagger-ui.path=/swagger-ui.html
```

No profiles, no logging config, no Jackson customisation, no OpenAPI metadata (title, version, description).

### 2.3 Local environment observed

| Item | Observed |
| --- | --- |
| `java` on PATH | OpenJDK **25.0.5** (Microsoft build) |
| `JAVA_HOME` | `C:\java\jdk\jdk-21` → OpenJDK **21** (build 21+35-2513) |
| `mvn` on PATH | **Not found** (`mvn : The term 'mvn' is not recognized…`) |
| Maven wrapper in repo | **None** (no `mvnw`, no `.mvn/`) |
| Maven used for baseline | Cached distribution **Apache Maven 3.10.2** from `~/.m2/wrapper/dists/` |
| Git | Project directory is **not a git repository** |

---

## 3. Repository Structure

```
spring-web-c-kakum-lodge/
├── pom.xml                         Maven build
├── README.md                       Endpoint list, run instructions
├── .gitignore                      Ignores target/, IDE files
├── src/main/java/com/kakum/lodge/
│   ├── LodgeApiApplication.java    @SpringBootApplication entry point (main)
│   ├── controller/                 HTTP layer: CabinController, BookingController
│   ├── service/                    Business logic: CabinService, BookingService
│   ├── repository/                 In-memory storage: CabinRepository, BookingRepository
│   ├── model/                      Internal domain objects: Cabin, Booking
│   ├── dto/                        API contracts: CabinRequest/Response, BookingRequest/Response
│   ├── exception/                  BadRequestException, NotFoundException
│   └── web/                        GlobalExceptionHandler (+ nested ApiError record)
├── src/main/resources/application.properties
└── src/test/java/com/kakum/lodge/
    ├── CabinApiTest.java           5 MockMvc tests
    └── BookingApiTest.java         9 MockMvc tests
```

Package-by-layer organisation. Everything lives under `com.kakum.lodge`, so `@SpringBootApplication` component scanning finds all beans. Existing documentation is limited to `README.md`; there is no separate OpenAPI YAML/JSON file in the repository.

---

## 4. Existing Architecture

### 4.1 Layer responsibilities

| Layer | Classes | Responsibility (confirmed) |
| --- | --- | --- |
| Controller | `CabinController`, `BookingController` | Map HTTP to Java: route, bind path/query/body, trigger validation with `@Valid`, choose status code and `Location` header. No business logic. |
| Service | `CabinService`, `BookingService` | Business rules (existence checks, date rule), conversion between DTOs and models (`toResponse`), throwing domain exceptions. |
| Repository | `CabinRepository`, `BookingRepository` | Store and retrieve models; assign IDs; seed demo data in the constructor. |
| Model | `Cabin`, `Booking` | Immutable internal representation. Never returned directly by a controller. |
| DTO | `*Request`, `*Response` records | Public API contract. Request DTOs carry validation annotations. |
| Error handling | `GlobalExceptionHandler` | Turns `NotFoundException` → 404, `BadRequestException` → 400, `MethodArgumentNotValidException` → 400 with field errors. |

### 4.2 Dependency injection

All production beans use **constructor injection** with `final` fields and a single constructor, so no `@Autowired` is needed:

- `CabinController(CabinService)`, `BookingController(BookingService)`
- `CabinService(CabinRepository)`, `BookingService(BookingRepository, CabinRepository)`

This is consistent everywhere in `src/main`. Only the tests use field injection (`@Autowired MockMvc`), which is normal for test classes.

### 4.3 Booking creation request — sequence

```mermaid
sequenceDiagram
    autonumber
    actor Client as Front desk client
    participant DS as DispatcherServlet
    participant BC as BookingController
    participant V as Bean Validation
    participant BS as BookingService
    participant CR as CabinRepository
    participant BR as BookingRepository
    participant GEH as GlobalExceptionHandler

    Client->>DS: POST /api/bookings (JSON)
    DS->>DS: Jackson → BookingRequest
    alt malformed JSON / bad date format
        DS-->>Client: 400 (Spring default error body, no "message"/"fields")
    end
    DS->>V: @Valid BookingRequest
    alt constraint violation
        V-->>GEH: MethodArgumentNotValidException
        GEH-->>Client: 400 ApiError { message:"Invalid request", fields:{...} }
    end
    DS->>BC: create(request)
    BC->>BS: create(request)
    BS->>CR: existsById(cabinId)
    alt cabin missing
        BS-->>GEH: NotFoundException
        GEH-->>Client: 404 ApiError
    end
    BS->>BS: checkOut.isAfter(checkIn)?
    alt not after
        BS-->>GEH: BadRequestException
        GEH-->>Client: 400 ApiError
    end
    Note over BS,BR: No overlap check, no duplicate check, no lock
    BS->>BR: save(new Booking(null, ...))
    BR->>BR: id = sequence.incrementAndGet(); store.put(id, booking)
    BR-->>BS: saved Booking
    BS-->>BC: BookingResponse (via toResponse)
    BC-->>Client: 201 Created, Location: /api/bookings/{id}, body
```

### 4.4 Architecture observations

- **Business rules are in the right layer** (confirmed): the cabin-existence and date rules are in `BookingService.checkRequest`, not in the controller or repository. Shape rules (not null, min) are on the DTO.
- **Entities are not exposed** (confirmed): controllers only receive/return DTO records. Mapping happens in the static `toResponse` methods of each service.
- **Duplication** (minor, confirmed): `CabinRepository` and `BookingRepository` repeat the same map/sequence/save/sort pattern; controllers repeat the same `Location`-header block. At this size the duplication is readable and not worth abstracting.
- **Seed data lives in repository constructors** (confirmed): the tests depend on it (booking ids 1–2, cabin ids 1–3, next ids 3 and 4). Any change to seeding or ID generation will break existing tests.

---

## 5. Existing API Contract

All endpoints consume/produce JSON. Statuses below are from the code and, where marked ✓, observed at runtime or asserted by a test.

| Method | Path | Request | Success | Error responses | Notes |
| --- | --- | --- | --- | --- | --- |
| GET | `/api/cabins` | — | 200 `CabinResponse[]` sorted by id ✓ | — | |
| GET | `/api/cabins/{id}` | path `Long id` | 200 `CabinResponse` | 404 unknown ✓; 400 non-numeric id ✓ (Spring default body) | |
| POST | `/api/cabins` | `CabinRequest` | **201** + `Location: …/api/cabins/{id}` + body ✓ | 400 validation ✓ | `Location` built from current request URI |
| PUT | `/api/cabins/{id}` | `CabinRequest` | 200 `CabinResponse` ✓ | 404 unknown; 400 validation | Full replace; **not** an upsert |
| DELETE | `/api/cabins/{id}` | — | **204** no body ✓ | 404 unknown | Does **not** check for bookings ✓ (see §13) |
| GET | `/api/bookings` | optional query `Long cabinId` | 200 `BookingResponse[]` sorted by id ✓ | 400 non-numeric `cabinId` | Unknown `cabinId` returns `[]`, not 404 (code) |
| GET | `/api/bookings/{id}` | path `Long id` | 200 `BookingResponse` ✓ | 404 unknown ✓ | |
| POST | `/api/bookings` | `BookingRequest` | **201** + `Location: …/api/bookings/{id}` + body ✓ | 400 validation ✓; 404 unknown cabin ✓; 400 check-out ≤ check-in ✓; 400 malformed JSON ✓ | Overlaps and duplicates accepted ✓ |
| PUT | `/api/bookings/{id}` | `BookingRequest` | 200 `BookingResponse` ✓ | 404 unknown booking ✓; 404 unknown cabin; 400 dates/validation | Can move a booking to another cabin |
| DELETE | `/api/bookings/{id}` | — | **204** ✓ | 404 unknown / already deleted ✓ | Hard delete |

Framework-level responses observed: unknown route → 404, unsupported method (e.g. PATCH) → 405, both with the Spring default error body.

### 5.1 Backward-compatibility constraints for later phases

1. Paths, methods and status codes above (especially 201 + `Location` on POST, 204 on DELETE, 200 on PUT).
2. Response field names: `id, cabinId, checkIn, checkOut, guests, guestName, phone` and `id, name, sleeps, nightlyRate`.
3. Dates serialised as ISO `yyyy-MM-dd` strings.
4. Error body shape `{timestamp, status, error, message, fields}`, with `fields` keyed by request property name (tests assert `$.fields.checkIn`, `$.fields.guests`, `$.fields.name`, `$.fields.nightlyRate`).
5. Sequential numeric IDs; tests assert the next ids (`/api/bookings/3`, `/api/cabins/4`).
6. `GET /api/bookings` returns a **JSON array**, and `?cabinId=2` returns exactly the one seeded booking. If later phases add history or soft-deleted records, they must not appear in these lists unless intended, or `listsBookings` (expects 2) breaks.
7. `BookingRequest` currently has no idempotency key; adding a *required* field or header would break existing clients. Any new input must be optional.

---

## 6. Domain Model and DTO Assessment

### 6.1 Models — `model/Cabin.java`, `model/Booking.java`

- Plain classes with **all fields `private final`**, a full constructor, getters only, no setters → **immutable** (confirmed). Changes are made by constructing a new instance (see `BookingRepository.save`).
- `Long id` is nullable on purpose: `null` means "not yet stored"; the repository assigns the id.
- Money uses `BigDecimal` (`Cabin.nightlyRate`) — correct choice for currency.
- Dates use `LocalDate` — correct for whole-day stays with no time zone.
- No `equals`/`hashCode`/`toString`. Nothing currently needs them; a future duplicate check should compare chosen fields explicitly rather than rely on object equality.
- `Booking` holds only `cabinId` (a `Long`), not a `Cabin` reference — a simple, appropriate link for an in-memory store.
- `Booking` has **no price, status, created/updated timestamp, or version** — relevant to history and seasonal pricing (missing features).

*Record vs class:* the models could be records, but there is no concrete benefit today — they are already immutable and records would change nothing behaviourally. No change recommended.

### 6.2 DTOs — `dto/*.java`

All four are **records** (immutable, concise, auto-generated accessors) — a good fit for API contracts.

| DTO | Fields and constraints |
| --- | --- |
| `CabinRequest` | `@NotBlank name`, `@Min(1) int sleeps`, `@NotNull @DecimalMin("0.00") BigDecimal nightlyRate` |
| `CabinResponse` | `id, name, sleeps, nightlyRate` |
| `BookingRequest` | `@NotNull Long cabinId`, `@NotNull LocalDate checkIn`, `@NotNull LocalDate checkOut`, `@Min(1) int guests`, `@NotBlank guestName`, `@NotBlank phone` |
| `BookingResponse` | `id, cabinId, checkIn, checkOut, guests, guestName, phone` |

Observations:

- **Separation of API and internal model** is clean: DTOs never reach the repository; models never reach the controller.
- `sleeps` and `guests` are primitive `int`. A missing value becomes `0`, which `@Min(1)` then rejects — so "missing" and "zero" both produce a validation error. Works, but the message is "must be greater than or equal to 1" rather than "must not be null".
- `nightlyRate` accepts `0.00` (free cabin) and has no `@Digits` scale limit — potential risk, not a stated requirement.
- `guestName` and `phone` have no length or format limits — potential risk.
- No rule that `guests ≤ cabin.sleeps` — observed: 9 guests accepted for "Canopy" (sleeps 2). Not stated as a requirement, so classified as a potential business gap, not a defect.
- No rule against past check-in dates — observed: a 2020 booking was accepted. Same classification.
- The cross-field rule "check-out after check-in" is enforced in the service, not on the DTO. Both are valid places; the service placement keeps the existing 400 `BadRequestException` path.

---

## 7. Repository and Concurrency Assessment

### 7.1 What the repositories do (confirmed)

| Concern | Implementation | Assessment |
| --- | --- | --- |
| Storage | `Map<Long, X> store = new ConcurrentHashMap<>()` | Thread-safe for individual operations (`get`, `put`, `remove`, `containsKey`). No `ConcurrentModificationException` while iterating. |
| ID generation | `AtomicLong sequence`; `incrementAndGet()` when `id == null` | Unique IDs even under concurrent creates. IDs are never reused after delete. Starts at 1. |
| Save | Builds a new immutable copy with the id, then `store.put(id, saved)` | Same method is used for insert and update (upsert semantics at repository level). |
| Find all | `store.values().stream().sorted(by id).toList()` | Returns a new unmodifiable list; iteration is *weakly consistent* (may or may not include a write that happens during the call). Sorts every call: O(n log n). |
| Find by cabin | `findAll()` then filter | Full scan + full sort, then filter. Fine for a lodge; would not scale to large data. |
| Delete | `store.remove(id)` | Hard delete; nothing kept. |
| Exists | `store.containsKey(id)` (cabins only) | |
| Seed data | Constructor calls `save(...)` | Deterministic ids relied on by tests. |

Immutable models mean that once an object is in the map, no thread can change it underneath another thread — a real strength.

### 7.2 Key distinction: a thread-safe collection ≠ an atomic business operation

`ConcurrentHashMap` guarantees that **each single call** is safe. It does **not** guarantee that a **sequence** of calls made by the service behaves as one unit. Between two calls, another request thread can run and change the data. This pattern is called **check-then-act**: you check a condition, then act on it, assuming the condition is still true — but it may not be.

Analogy for the review: two receptionists look at the same paper calendar, both see the cabin is free for 20–23 Dec, and both write a booking. Each individual pen stroke was "safe"; the combined decision was not.

### 7.3 Check-then-act sequences found

| # | Where | Sequence | Possible outcome under concurrency | Classification |
| --- | --- | --- | --- | --- |
| 1 | `BookingService.create` | `cabins.existsById` → `bookings.save` | Cabin deleted between check and save → booking for a non-existent cabin. | Potential risk |
| 2 | `BookingService.update` | `find(id)` → `checkRequest` → `bookings.save(id, …)` | A concurrent `DELETE` lands between `find` and `save`; `save` does `put` and **re-creates the deleted booking**. Client that deleted got 204, but the booking is back. | Potential risk |
| 3 | `CabinService.update` | `find(id)` → `cabins.save(id, …)` | Same "resurrection" of a concurrently deleted cabin. | Potential risk |
| 4 | `BookingService.delete` / `CabinService.delete` | `find(id)` → `deleteById` | Two concurrent deletes can both return 204. Harmless. | Low risk |
| 5 | Two concurrent `PUT`s to the same booking | Each `find` → `save` | Last write wins silently; no version check, no conflict signal (lost update). | Potential risk |
| 6 | **Future** overlap check | `findByCabinId` → compare → `save` | If overlap detection is added naively, two concurrent overlapping requests can both pass the check and both be saved. **This is the central concurrency problem for Phase 1+.** | Risk for upcoming work |

None of these were reproduced (no concurrent test exists and none was written in this phase). They follow directly from the code structure: there is no `synchronized`, lock, `compute`/`putIfAbsent`, or version field anywhere in `src/main`.

### 7.4 What is fine

- ID uniqueness (`AtomicLong`).
- Reads never see a half-built object (immutable models, safe publication via `ConcurrentHashMap`).
- No shared mutable state in services or controllers (all fields are `final` references to beans).

### 7.5 In-memory persistence limits (confirmed)

All data is lost on restart; nothing is shared between multiple instances of the app. Any locking solution chosen later only protects a **single JVM**. This is acceptable for the lab but must be stated when defending a design.

---

## 8. Existing Business Rules

What happens today, per operation (from `BookingService` and confirmed by tests/probes):

| Operation | Order of checks | Outcome |
| --- | --- | --- |
| **Create** | 1. Bean Validation on `BookingRequest` → 400 with `fields`. 2. Cabin exists? → else 404 `"Cabin {id} not found"`. 3. `checkOut.isAfter(checkIn)`? → else 400 `"Check-out must be after check-in"`. 4. Save with new id. | 201 + Location |
| **Update** | 1. Bean Validation → 400. 2. Booking exists? → else 404 `"Booking {id} not found"`. 3. Cabin exists? → 404. 4. Date rule → 400. 5. Save, replacing the old record. | 200 |
| **Delete** | Booking exists? → else 404. Remove. | 204 |
| Cabin does not exist (booking create/update) | `NotFoundException` | 404 |
| Booking does not exist (get/update/delete) | `NotFoundException` | 404 |
| Check-out not after check-in (equal or earlier) | `BadRequestException` | 400 |

Note on ordering: because the cabin check runs before the date check, a request with an unknown cabin **and** bad dates returns 404, not 400.

### 8.1 Rule inventory against the new requirements

| Rule | Status |
| --- | --- |
| Required fields / guests ≥ 1 | **Exists** (DTO) |
| Cabin must exist | **Exists** (`checkRequest`) |
| Check-out strictly after check-in | **Exists** (`checkRequest`) |
| Reject overlapping bookings for same cabin | **Missing feature** — observed 201 for 2026-12-21→22 on cabin 2, which is already booked 2026-12-20→23 |
| Allow adjacent (back-to-back) bookings | **Not applicable yet** — no overlap logic to get wrong |
| Repeated request does not duplicate | **Missing feature** — two identical POSTs created ids 4 and 5 |
| Preserve booking history | **Missing feature** — update overwrites, delete removes |
| Support seasonal pricing | **Missing feature** — no price on `Booking`; single `Cabin.nightlyRate` |
| Guests ≤ cabin capacity | Not enforced (not stated as a requirement) |
| No bookings in the past | Not enforced (not stated as a requirement) |
| Cannot delete a cabin with bookings | Not enforced (see §13, finding W2) |

---

## 9. Exception Handling and Validation

### 9.1 Application-handled errors — `web/GlobalExceptionHandler`

`@RestControllerAdvice` with a nested record:

```java
public record ApiError(Instant timestamp, int status, String error, String message, Map<String, String> fields) {}
```

| Exception | Handler | Status | `message` | `fields` |
| --- | --- | --- | --- | --- |
| `NotFoundException` | `notFound` | 404 | exception message | `{}` |
| `BadRequestException` | `badRequest` | 400 | exception message | `{}` |
| `MethodArgumentNotValidException` | `invalid` | 400 | `"Invalid request"` | field → default message, insertion-ordered (`LinkedHashMap`) |

- **Field-level validation errors are returned** (confirmed by tests and probe: `{"fields":{"cabinId":"must not be null"}}`). If a field has two violations, only the last one is kept (`Map.put` overwrites).
- **No 409 Conflict** handler and no `ConflictException` exist.
- **No catch-all** handler for unexpected exceptions; Spring's default 500 response would be used.

### 9.2 Errors the handler does *not* cover (observed at runtime)

These fall through to Spring Boot's default error response, which has a **different shape** — no `message`, no `fields`, but an extra `path`:

| Trigger | Status | Body observed |
| --- | --- | --- |
| Malformed JSON (`{bad json`) | 400 | `{"timestamp","status":400,"error":"Bad Request","path":"/api/bookings"}` |
| Wrong date format (`"20-12-2026"`) | 400 | same shape |
| Non-numeric path id (`/api/bookings/abc`) | 400 | same shape |
| Unsupported method (`PATCH`) | 405 | same shape |
| Unknown route | 404 | same shape |

So error responses are **consistent only for the application's own exceptions**. A client parsing `message` or `fields` gets nothing for a malformed body.

---

## 10. Existing Test Coverage

Both test classes use `@SpringBootTest` + `@AutoConfigureMockMvc` (full application context, mock servlet — no real HTTP port) and `@DirtiesContext(AFTER_EACH_TEST_METHOD)`, which **rebuilds the Spring context after every test** so the in-memory seed data is fresh. This makes tests isolated but slow (14 context starts; `BookingApiTest` took 73 s in the baseline run).

### 10.1 `CabinApiTest` (5 tests)

| Test | Request | Expects | Protects |
| --- | --- | --- | --- |
| `listsCabins` | GET `/api/cabins` | 200, 3 items, first is `"Canopy"` | Listing, id ordering, seed data |
| `createsACabin` | POST valid body | 201, `Location` ends `/api/cabins/4`, `sleeps` = 2 | Creation contract, Location header, sequential ids |
| `updatesACabin` | PUT `/api/cabins/3` | 200, `id` = 3, `name` = `"Treetop"` | Full-replace update keeps id |
| `deletesACabin` | DELETE `/3`, then GET `/3` | 204, then 404 | Delete removes the resource |
| `rejectsAnInvalidCabin` | POST blank name, sleeps 0, no rate | 400, `fields.name` and `fields.nightlyRate` present | Validation + field-error contract |

### 10.2 `BookingApiTest` (9 tests)

| Test | Request | Expects | Protects |
| --- | --- | --- | --- |
| `listsBookings` | GET `/api/bookings` | 200, 2 items | Listing all bookings |
| `listsBookingsForACabin` | GET `?cabinId=2` | 200, 1 item, `"Efua Sarpong"` | Cabin filter |
| `createsABooking` | POST cabin 3, 2027-01-08→11 | 201, `Location` ends `/api/bookings/3`, `cabinId` 3, `checkIn` ISO string | Creation contract, date serialisation |
| `getsABooking` | GET `/1` | 200, `"Efua Sarpong"` | Fetch by id |
| `updatesABooking` | PUT `/2` | 200, `id` 2, `guests` 5 | Update keeps id |
| `deletesABooking` | DELETE `/1`, GET `/1` | 204, then 404 | Cancellation removes booking |
| `refusesABookingForAnUnknownCabin` | POST cabinId 99 | 404 | Cabin must exist |
| `refusesACheckOutThatIsNotAfterCheckIn` | POST check-out = check-in | 400 | Date rule (equal dates rejected) |
| `rejectsAnInvalidBooking` | POST missing dates, guests 0, blank name | 400, `fields.checkIn`, `fields.guests` | Validation + field-error contract |

### 10.3 Missing coverage

| Area | Gap |
| --- | --- |
| Overlapping bookings | No test (and no feature) |
| Adjacent non-overlapping bookings (check-out day = next check-in day) | No test |
| Repeated identical booking requests | No test |
| Concurrent booking requests | No test; no multithreaded tests at all |
| Booking history | No test (and no feature) |
| Booking conflicts (409) | No test (and no 409 exists) |
| Error response consistency | Only `fields` presence is checked; `message`, `status`, `error`, `timestamp` never asserted; malformed JSON / type mismatch never tested |
| Regression gaps in existing endpoints | Not tested: GET `/api/cabins/{id}` success and 404; PUT/DELETE on unknown ids; PUT booking with bad dates/unknown cabin; GET booking 404 on a never-existing id; `?cabinId` for unknown cabin; cabin delete with bookings |
| Unit tests | None — all tests are full-context integration tests; service logic is never tested in isolation |

---

## 11. Baseline Test Results

### 11.1 Environment limitation encountered

`mvn` is **not on the PATH** and the repository has **no Maven wrapper**, so the literal command `mvn test` cannot run in this shell:

```
mvn : The term 'mvn' is not recognized as the name of a cmdlet, function, script file, or operable program.
```

The machine does have cached Maven distributions in `~/.m2/wrapper/dists/`. The baseline was run with the same goal (`test`) using the newest cached Maven, with `JAVA_HOME` set to the JDK 21 that matches `pom.xml` (the `java` on PATH is JDK 25).

### 11.2 Exact command

```bash
export JAVA_HOME="/c/java/jdk/jdk-21"
~/.m2/wrapper/dists/apache-maven-3.10.2-bin/52rb6p36hsf7shr1q6d1tp6eph/apache-maven-3.10.2/bin/mvn test
```

`mvn -version` output:

```
Apache Maven 3.10.2 (61b8bc355f4c4325463c22aa9afe4e7811a290f8)
Java version: 21, vendor: Oracle Corporation, runtime: C:\java\jdk\jdk-21
Default locale: en_US, platform encoding: UTF-8, time zone: Africa/Accra
OS name: "windows 11", version: "10.0", arch: "amd64", family: "windows"
```

### 11.3 Actual results

```
[INFO] Running com.kakum.lodge.BookingApiTest
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 73.41 s -- in com.kakum.lodge.BookingApiTest
[INFO] Running com.kakum.lodge.CabinApiTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 6.842 s -- in com.kakum.lodge.CabinApiTest
[INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
[INFO] Total time:  06:18 min
```

| Tests run | Failures | Errors | Skipped | Exit code |
| --- | --- | --- | --- | --- |
| **14** | **0** | **0** | **0** | **0** |

Total time includes 194 dependency download log lines (first resolution of some artifacts) and slow first-context startup; it is not representative of steady-state test time.

### 11.4 Warnings in the log (not failures)

- `SpringDoc /v3/api-docs endpoint is enabled by default…` and `…/swagger-ui.html endpoint is enabled by default…` — once per context start (14×).
- `WARNING: A Java agent has been loaded dynamically (…byte-buddy-agent-1.18.15.jar)` — Mockito's inline mock maker on JDK 21; harmless now, will become an error in a future JDK unless configured.

### 11.5 Runtime probes (read-only, unmodified code)

To gather evidence beyond the tests, the unmodified application was started (`spring-boot:run` on port 8089) and probed with `curl`. Results are cited throughout this document. Notably: overlapping booking → 201; identical repeat POST → two bookings; deleting cabin 2 → 204 while booking 1 (cabin 2) is still served with 200. The server was stopped afterwards. The `target/` directory was produced by these builds (it is in `.gitignore`).

---

## 12. Confirmed Strengths

| # | Strength | Evidence |
| --- | --- | --- |
| S1 | Clear controller → service → repository layering; controllers contain no business logic | `BookingController`, `CabinController` methods are 1–4 lines delegating to services |
| S2 | Consistent constructor injection with `final` fields | All four beans' constructors |
| S3 | API contracts separated from internal models | `dto/*` records vs `model/*`; mapping in `BookingService.toResponse`, `CabinService.toResponse` |
| S4 | Immutable domain models and DTOs | `Cabin`, `Booking` all-`final` fields; DTOs are records |
| S5 | Correct data types for the domain | `BigDecimal nightlyRate`, `LocalDate checkIn/checkOut` |
| S6 | Correct REST semantics for create and delete | `ResponseEntity.created(location)` (201 + Location); `noContent()` (204) |
| S7 | Declarative input validation with field-level error reporting | `@Valid` on POST/PUT; `GlobalExceptionHandler.invalid` |
| S8 | Thread-safe storage primitives and unique ID generation | `ConcurrentHashMap`, `AtomicLong.incrementAndGet()` in both repositories |
| S9 | Isolated, readable contract tests that pin the public behaviour | `@DirtiesContext(AFTER_EACH_TEST_METHOD)`; descriptive test names |
| S10 | Green baseline | 14/14 tests pass (§11) |

---

## 13. Confirmed Weaknesses and Risks

| ID | Finding | Evidence (file → method) | Explanation | Business impact | Type |
| --- | --- | --- | --- | --- | --- |
| W1 | Overlapping bookings accepted | `BookingService.checkRequest`, `BookingService.create` | Only cabin existence and date order are checked. Probe: cabin 2 booked 12-20→23, new 12-21→22 returned 201. | Double-booked cabins; guests turned away | **Missing feature** |
| W2 | Deleting a cabin orphans its bookings | `CabinService.delete` | Only checks the cabin exists; never consults `BookingRepository`. Probe: DELETE cabin 2 → 204, GET booking 1 (cabin 2) → 200. | Bookings referencing a cabin that no longer exists; front desk cannot see what was booked | **Confirmed defect** (referential integrity violated; the API refuses to *create* such a booking, but allows reaching the same state via delete) |
| W3 | Repeated requests create duplicates | `BookingService.create`; `BookingRequest` has no idempotency key | Every POST creates a new id. Probe: identical POSTs → ids 4 and 5. | Duplicate bookings after a network retry or double-click | **Missing feature** |
| W4 | No booking history | `BookingRepository.save` (`store.put` overwrites), `BookingRepository.deleteById` (`store.remove`) | Previous versions and cancelled bookings are lost permanently. | Cannot resolve disputes ("I booked for 3 nights") | **Missing feature** |
| W5 | No pricing captured on a booking | `Booking` (no price field); `Cabin.nightlyRate` single value | Price is not computed or stored at booking time; a later rate change would leave no record of what was agreed. | Seasonal pricing has nowhere to plug in; disputes about price unresolvable | **Missing feature** |
| W6 | Check-then-act sequences are not atomic | `BookingService.create/update/delete`, `CabinService.update/delete` | See §7.3. Thread-safe map ≠ atomic multi-step operation. Update can resurrect a concurrently deleted record; concurrent PUTs lose updates. | Rare but real data corruption under load; will directly undermine overlap detection if not addressed | **Potential risk** |
| W7 | No 409 Conflict path | `GlobalExceptionHandler` (no handler), `exception/` (no `ConflictException`) | Nothing can currently signal "valid request, but clashes with current state". | Overlap/duplicate rejection needs a status code to be added | **Missing feature** |
| W8 | Inconsistent error body for framework errors | `GlobalExceptionHandler` handles only 3 exception types | Malformed JSON, bad date format, type mismatch, 405 → Spring default body without `message`/`fields`, with `path`. | Clients must parse two error formats; poor message for a typo'd date | **Confirmed inconsistency** (potential risk for clients) |
| W9 | Only one message kept per field | `GlobalExceptionHandler.invalid` (`Map.put`) | Multiple violations on one field overwrite each other. | Minor UX issue | Potential risk (minor) |
| W10 | OpenAPI document does not match real behaviour | Generated `/v3/api-docs` | POSTs documented as 200 (actually 201), DELETEs as 200 (actually 204); no 400/404 responses; no error schema; title `"OpenAPI definition"`, version `v0`; operationIds `get_1`, `create_1`; media type `*/*`. No `@Operation`/`@Tag`/`@ApiResponse` annotations on controllers. | Consumers relying on Swagger get a wrong contract | **Confirmed defect** in documentation |
| W11 | Unknown `cabinId` filter returns empty list | `BookingService.list` → `BookingRepository.findByCabinId` | `GET /api/bookings?cabinId=99` returns `[]` rather than 404. | Ambiguous for clients ("no bookings" vs "no such cabin") | Design choice; **do not change** (compatibility) |
| W12 | Capacity and past-date rules absent | `BookingService.checkRequest` | 9 guests accepted for a 2-person cabin; 2020 dates accepted (probes). | Possibly invalid bookings | Potential business gap (not stated as requirement) |
| W13 | `findByCabinId` scans and sorts everything | `BookingRepository.findByCabinId` → `findAll` | O(n log n) per call; will be called on every booking create once overlap detection exists. | Negligible at lodge scale | Potential risk (performance, low) |
| W14 | Unused test dependency | `pom.xml` → `rest-assured` | Declared, never imported. | Build weight only | Minor |
| W15 | Slow test suite | `@DirtiesContext(AFTER_EACH_TEST_METHOD)` in both test classes | 14 full context starts. | Slower feedback as tests grow | Potential risk (do not change existing tests) |
| W16 | Tooling: no Maven wrapper, Maven not on PATH, project not under git | Repository root | `mvn test` cannot run as written on this machine; no way to diff or revert changes. | Reproducibility; reviewer cannot see what changed between phases | **Environment limitation** |

---

## 14. Recommendations for Later Phases

Prioritised; none implemented.

| Priority | Recommendation | Why / notes for defence |
| --- | --- | --- |
| P0 (before Phase 1) | Put the project under git and commit the untouched baseline. | Gives a provable "before" state and clean diffs for the review. |
| P0 | Agree how to run Maven (add a Maven wrapper, or put Maven on PATH). | Makes `mvn test` reproducible. Adding a wrapper adds files, so it needs your approval. |
| **P1** | **Overlap detection** in `BookingService` using half-open intervals `[checkIn, checkOut)`: two stays overlap iff `a.checkIn < b.checkOut && b.checkIn < a.checkOut`. Exclude the booking being updated from the comparison. | Half-open intervals make back-to-back stays (check-out 23rd, next check-in 23rd) legal, which matches how lodges operate. |
| **P1** | Make "check overlaps + save" **atomic** — e.g. serialise booking writes per cabin inside the service (a lock per `cabinId`) so the check and the write cannot interleave. | Directly addresses §7.2/§7.3. Keep it in the service: the repository should stay a simple store. Single-JVM only — state that limitation. |
| **P1** | Add a `ConflictException` + 409 handler in `GlobalExceptionHandler` returning the same `ApiError` shape. | 409 = "request is valid but conflicts with current state", distinct from 400 (malformed) and 404. |
| **P1** | Tests: overlap rejected (409), adjacent allowed (201), update that overlaps another booking (409), update of a booking against itself (200), concurrent overlapping creates → exactly one 201. | Protects the new rule and its concurrency guarantee. |
| P2 | Idempotency via an **optional** `Idempotency-Key` request header: same key + same body → return the original 201 response; same key + different body → 409 (or 422). Store keys atomically (`ConcurrentHashMap.computeIfAbsent`/`putIfAbsent`). | Optional header keeps existing clients and tests compatible (§5.1 item 7). |
| P2 | Booking history: append-only record of each create/update/cancel (what, when, previous values). Keep existing GET list behaviour unchanged. | Dispute resolution; must not change `listsBookings` count. |
| P2 | Decide what cabin deletion should do when bookings exist (likely 409). | Fixes W2 — but this **changes existing behaviour**, so it needs your sign-off; existing `deletesACabin` deletes cabin 3, which has no seeded bookings, so it would still pass. |
| P3 | Capture the agreed price on the booking at creation time, computed by a single pricing component in the service layer that today just uses `nightlyRate × nights`. | Introduces one seam for seasonal pricing later, without building a strategy framework now. Adding a field to `BookingResponse` is additive (backward compatible). |
| P3 | Handle `HttpMessageNotReadableException` and `MethodArgumentTypeMismatchException` in `GlobalExceptionHandler` with the existing `ApiError` shape. | Fixes W8. Changes error bodies only for cases no test asserts today. |
| P3 | Improve OpenAPI: `@Tag`, `@Operation`, `@ApiResponse` for 201/204/400/404/409, and API title/version in config. | Fixes W10; documentation-only. |
| P4 | Consider capacity (`guests ≤ sleeps`) and past-date rules — only if the business confirms them. | Not stated requirements; don't add speculatively. |

Explicitly **not** recommended: introducing repository interfaces, factories, builders, or a pricing strategy hierarchy now. There is one implementation of each thing; an interface would add indirection without a second implementation or a testing need that requires it.

### SOLID and engineering standards — summary

| Principle / standard | Assessment |
| --- | --- |
| **SRP** | Good. Controllers = HTTP, services = rules + mapping, repositories = storage. The only mixed concern is seed data inside repositories, acceptable for a demo. |
| **OCP** | Neutral. Adding overlap rules means editing `BookingService.checkRequest`, which is reasonable — there is no family of variants yet to justify extension points. Seasonal pricing will need one well-placed seam (see P3), not a framework. |
| **LSP** | Only inheritance is the two exceptions extending `RuntimeException`; they substitute correctly. Nothing else applies. |
| **ISP** | No interfaces exist; nothing to assess. Repositories expose small, focused method sets. |
| **DIP** | Services depend on concrete repository classes. This is a deliberate simplicity trade-off; Spring still injects them, so tests could substitute subclasses or mocks. Introducing interfaces would only pay off with a second implementation (e.g. a database). |
| Constructor injection | Consistent (§4.2). |
| Naming | Clear and conventional (`BookingService`, `findByCabinId`, `checkRequest`). `checkRequest` could be more specific once it contains more rules. |
| Method size | All methods are short (≤ 8 lines). |
| Encapsulation / immutability | Strong (§6). |
| Collections | `ConcurrentHashMap` appropriate; `LinkedHashMap` for ordered field errors appropriate; `toList()` returns unmodifiable lists. |
| Error handling | Good for app exceptions, inconsistent for framework errors (W8); no 409. |
| Testability | Good via MockMvc; no unit-level tests; slow context resets. |
| Separation of concerns | Good. |

---

## 15. Phase 0 Conclusion

The investigation is **complete**. Every file in the repository was read, the original baseline was run (14/14 passing), and key behaviours were confirmed against the running, unmodified application.

No application source code, tests, or configuration were changed. The only files created are this document and the build output in `target/` (git-ignored).

### Remaining unknowns

1. **Overlap semantics** — whether a check-out day may equal another booking's check-in day (recommended: yes, half-open intervals). Needs business confirmation.
2. **Idempotency contract** — which mechanism the lab brief expects (client-supplied key vs. server-side detection of identical bodies), and for how long keys are remembered.
3. **History scope** — whether history must be exposed via an API endpoint or only retained internally, and whether cancellation becomes a soft delete (must keep DELETE → 204 and subsequent GET → 404 for `deletesABooking`).
4. **Cabin deletion with bookings** — whether to block (409) or keep current behaviour.
5. **Lab brief** — `README.md` refers to a separate lab brief that is not in the repository; it may contain assessment criteria not reflected here.
6. **Tooling** — whether you want a Maven wrapper added and the project placed under git.
7. **Concurrency findings** in §7.3 are derived from code analysis; they were not reproduced by a concurrent test in this phase.
