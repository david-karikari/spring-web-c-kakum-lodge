# API Design and Technical Decisions

**Project:** Kakum Lodge — Spring Web Fundamentals (`cabins-api`)
**Phase:** 1 — Design only. No source code, tests, dependencies or configuration were changed.
**Baseline:** [`docs/EXISTING_SYSTEM_ASSESSMENT.md`](EXISTING_SYSTEM_ASSESSMENT.md) (finding IDs such as **W1** refer to its §13).
**Date:** 2026-12-19
**Status:** **Approved** — all decisions D1–D12 (§13) approved as recommended on 2026-12-19.
**Amendment 1 (2026-12-20) — concurrency and consistency:** A1 stale-lock-safe cancellation (§6.1, §6.4, §6.5); A2 cabin rate updates take the cabin lock (§6.1, §6.3, §6.4, new §6.9, §8.4, §10.1); A3 booking/history consistency (§6.1, §7.2, new §7.5). Supporting updates in §11.2 (T32–T37), §12 and Appendix A. **D1–D12 are unchanged.** Amendment **approved** on 2026-12-20.

---

## 1. Purpose and Scope

### 1.1 Purpose

Define *how* the booking API will meet the new business requirements before any code is written, so every decision can be reviewed, approved and defended:

| # | Requirement | Baseline finding | Section |
| --- | --- | --- | --- |
| R1 | Prevent overlapping bookings for the same cabin | W1 | §4, §6 |
| R2 | Make repeated booking requests safe against network retries | W3 | §5 |
| R3 | Preserve booking history to reconstruct disputed stays | W4 | §7 |
| R4 | Prepare for seasonal pricing without unnecessary complexity | W5 | §8 |
| R5 | Preserve existing endpoints and compatible behaviour | §5.1 of baseline | §10 |
| R6 | Appropriate status codes and consistent error responses | W7, W8 | §9 |

### 1.2 In scope

Booking creation, update and cancellation; a new read-only history endpoint; price capture; a 409 Conflict path; consistent error bodies for malformed input.

### 1.3 Out of scope (unless approved — see §13)

Persistence to a database; authentication or per-client key scoping; multi-instance deployment; capacity (`guests ≤ sleeps`) and past-date rules; changing cabin deletion behaviour (W2); real seasonal rate tables.

### 1.4 Design principles applied

- **Keep the layering.** Controllers translate HTTP; services own rules and atomicity; repositories only store.
- **Add, don't change.** Every API change is an *addition* (optional header, extra response fields, new endpoint). No existing path, method, success status or field name changes.
- **Concrete classes only.** Each new class exists because it has one clear job *and* is reused or must be tested in isolation. No interfaces: there is exactly one implementation of everything.
- **Honest guarantees.** All guarantees are single-JVM and in-memory, exactly like the existing data store.

---

## 2. Existing API Contract

Unchanged from the baseline (§5). Reproduced here as the reference that must not regress.

| Method | Path | Success | Errors today |
| --- | --- | --- | --- |
| GET | `/api/cabins` | 200 `CabinResponse[]` sorted by id | — |
| GET | `/api/cabins/{id}` | 200 `CabinResponse` | 404, 400 (bad id) |
| POST | `/api/cabins` | 201 + `Location` + body | 400 |
| PUT | `/api/cabins/{id}` | 200 `CabinResponse` | 404, 400 |
| DELETE | `/api/cabins/{id}` | 204 | 404 |
| GET | `/api/bookings[?cabinId=]` | 200 `BookingResponse[]` sorted by id (unknown `cabinId` → `[]`) | 400 (bad id) |
| GET | `/api/bookings/{id}` | 200 `BookingResponse` | 404 |
| POST | `/api/bookings` | 201 + `Location` + body | 400, 404 (cabin) |
| PUT | `/api/bookings/{id}` | 200 `BookingResponse` | 404 (booking/cabin), 400 |
| DELETE | `/api/bookings/{id}` | 204 | 404 |

Error body today: `ApiError {timestamp, status, error, message, fields}` for application exceptions; Spring's default body for framework errors (W8).

---

## 3. Proposed API Changes

All changes are additive.

| Change | Type | Compatible? |
| --- | --- | --- |
| `POST /api/bookings` accepts **optional** `Idempotency-Key` header | New optional input | Yes — clients that omit it behave as today, except for the overlap rule (§10.3) |
| `POST /api/bookings` replayed response carries `Idempotent-Replayed: true` header | New response header | Yes — absent on first-time responses |
| `POST` / `PUT /api/bookings` may return **409 Conflict** | New error status | Yes for existing tests; new outcome for overlapping input (that is the requirement) |
| `BookingResponse` gains `nights` and `totalPrice` | New response fields | Yes for tolerant clients (see §10.3) |
| `GET /api/bookings/{id}/history` | New endpoint | Yes — new path |
| Malformed JSON / type mismatch return `ApiError` shape (status stays 400) | Error body shape | Yes — same status; body becomes *richer* (adds `message`, `fields`; drops `path`) |

### 3.1 Proposed endpoint table (after Phase 2)

| Method | Path | Success | New error outcomes |
| --- | --- | --- | --- |
| POST | `/api/bookings` | 201 + `Location` (replay: same 201, same `Location`, same body, plus `Idempotent-Replayed: true`) | 409 overlap; 409 key reused with different payload; 400 blank/oversized key |
| PUT | `/api/bookings/{id}` | 200 | 409 overlap with *another* booking |
| DELETE | `/api/bookings/{id}` | 204 (now also writes a `CANCELLED` history event) | — |
| GET | `/api/bookings/{id}/history` | 200 `BookingEventResponse[]` oldest first | 404 if the id never existed |

All cabin endpoints are unchanged.

---

## 4. Booking Overlap Semantics

### 4.1 Rule

A stay occupies the **half-open interval `[checkIn, checkOut)`**: it includes the night of `checkIn` and every night up to, but **not including**, the night of `checkOut`. The guest leaves on the morning of `checkOut`.

Two stays for the **same cabin** overlap if and only if:

```
existing.checkIn < requested.checkOut  &&  requested.checkIn < existing.checkOut
```

### 4.2 Why this condition works

Think of it the other way round. Two stays do **not** overlap only when one finishes before the other starts:

- `requested` is entirely after `existing` → `requested.checkIn >= existing.checkOut`, or
- `requested` is entirely before `existing` → `requested.checkOut <= existing.checkIn`.

"Overlap" is the negation of "entirely before OR entirely after". By De Morgan's law:

```
NOT (r.checkIn >= e.checkOut  OR  r.checkOut <= e.checkIn)
  ==  r.checkIn < e.checkOut  AND  r.checkOut > e.checkIn
```

which is exactly the rule. It covers every arrangement — partial overlap at either end, one stay inside the other, identical stays — with two comparisons and no special cases. It relies on `checkIn < checkOut`, which the existing date rule already guarantees for new requests and which held for every stored booking.

### 4.3 Why adjacent bookings are allowed

Because `checkOut` is exclusive, a stay ending on the 23rd and one starting on the 23rd share no night: the first guest leaves in the morning, the next arrives in the afternoon. That is how lodges operate; rejecting it would leave a cabin empty for a night for no reason. With the strict `<` comparisons, `e.checkOut == r.checkIn` gives `r.checkIn < e.checkOut` = **false** → no overlap.

### 4.4 Examples

Existing booking 1: cabin 2, `2026-12-20 → 2026-12-23` (nights of 20, 21, 22).

| Requested (cabin 2) | `e.in < r.out` | `r.in < e.out` | Overlap? | Result |
| --- | --- | --- | --- | --- |
| 12-21 → 12-22 (inside) | 20<22 ✓ | 21<23 ✓ | **Yes** | 409 |
| 12-18 → 12-21 (overlaps start) | 20<21 ✓ | 18<23 ✓ | **Yes** | 409 |
| 12-22 → 12-26 (overlaps end) | 20<26 ✓ | 22<23 ✓ | **Yes** | 409 |
| 12-18 → 12-26 (surrounds) | ✓ | ✓ | **Yes** | 409 |
| 12-20 → 12-23 (identical) | ✓ | ✓ | **Yes** | 409 |
| 12-23 → 12-25 (starts on check-out day) | 20<25 ✓ | 23<23 ✗ | No | 201 |
| 12-17 → 12-20 (ends on check-in day) | 20<20 ✗ | 17<23 ✓ | No | 201 |
| 12-21 → 12-22 on **cabin 3** | — | — | No (different cabin) | 201 |

### 4.5 Updates

- An update is checked against all **other** active bookings for the *target* cabin (`request.cabinId`), **excluding the booking being updated** (`other.id != id`). Otherwise a booking would conflict with its own old dates (e.g. extending 20→23 to 20→24 would "overlap" itself).
- Moving a booking to a different cabin: check against bookings in the new cabin; the old cabin is freed by the save.
- If the updated dates overlap **another** booking → **409 Conflict**, and the stored booking is left **completely unchanged** (no partial update, no history event).

### 4.6 Where the rule lives

As a small method on the domain model, `Booking.overlaps(LocalDate checkIn, LocalDate checkOut)`. Reason: it is a fact about a booking, needs no Spring or repository, and can be unit-tested exhaustively with the table above. The *decision* (which bookings to compare, what to throw) stays in `BookingService`.

### 4.7 Order of checks (create and update)

Existing order is kept, and the overlap check is added last because it is the only one that depends on other bookings:

1. Bean Validation → 400 with `fields`
2. (update only) booking exists → 404
3. cabin exists → 404
4. `checkOut` after `checkIn` → 400
5. **no overlap → 409** *(new)*

---

## 5. Idempotency Contract

### 5.1 Problem

A client sends `POST /api/bookings`, the booking is created, but the response is lost (timeout, Wi-Fi drop). The client cannot know whether it worked. Retrying today creates a duplicate (W3). After §4 is implemented, the retry would instead get **409 overlap** — no duplicate, but the client cannot tell "my first attempt succeeded" from "someone else took the dates". Idempotency gives the client the original answer.

### 5.2 Alternatives considered

| Option | How | Verdict |
| --- | --- | --- |
| A. Rely on the overlap rule | Second identical POST hits its own booking → 409 | Prevents duplicates but gives the client a misleading error; does nothing for retries that do not overlap (there are none for bookings, but the client still cannot get its booking id). **Not sufficient alone.** |
| B. Server-side body fingerprint (dedupe identical bodies within N minutes) | Hash payload, reject/replay matches | Cannot distinguish a retry from a genuine second identical booking request; needs an arbitrary time window. **Rejected.** |
| C. **Optional `Idempotency-Key` header** (client-generated UUID per logical attempt) | Server remembers key → original result | Industry convention (Stripe, IETF draft `draft-ietf-httpapi-idempotency-key-header`); explicit intent; optional, so backward compatible. **Recommended.** |
| D. Client-supplied booking id / PUT-to-create | `PUT /api/bookings/{clientId}` | Changes the resource-id scheme and the POST contract; breaks seeded sequential ids. **Rejected.** |

### 5.3 Exact behaviour

Applies to `POST /api/bookings` only. `PUT` is already idempotent by definition (same body → same final state). `DELETE` keeps its existing 204-then-404 contract (asserted by `deletesABooking`).

| # | Situation | Behaviour |
| --- | --- | --- |
| 1 | **No header** | Exactly as today plus the new overlap rule. No key stored. Existing clients and all 14 existing tests are unaffected. |
| 2 | Header present but blank, or longer than 255 characters | **400** `ApiError`, message `"Idempotency-Key must be 1-255 characters"`. Nothing processed. |
| 3 | **New key** | Process normally. **If the result is 201**, store `key → (request, response snapshot, createdAt)`. Return 201. |
| 4 | New key, processing **fails** (400 / 404 / 409) | Return the error. **Do not store the key.** The request created nothing, so re-running it later is safe and lets the client retry after fixing input or after dates free up. |
| 5 | **Same key, identical payload** | Do **not** create anything. Return the **stored** response: **201**, same `Location`, same body, plus `Idempotent-Replayed: true`. The booking id is the original one. |
| 6 | **Same key, different payload** | **409 Conflict**, message `"Idempotency-Key has already been used with a different request"`. Nothing created. |
| 7 | **Two concurrent requests, same key** | Serialised on the key (§6.6). The first processes; the second **waits**, then sees the stored result and follows row 5 or 6. If the first failed (row 4), the second processes as a fresh request. Exactly one booking can result. |
| 8 | Same key, original booking **later updated or cancelled** | Still row 5: the replay returns the *original* 201 snapshot. Idempotency answers "what happened to my request", not "what is the booking now". The client can GET the booking or its history for current state. |

**"Identical payload"** means the parsed `BookingRequest` records are `equals()` — field-by-field equality of `cabinId, checkIn, checkOut, guests, guestName, phone`. JSON whitespace and field order therefore do not matter. No hashing is needed because the in-memory store can keep the record itself.

**Key scope** is global: the API has no authentication, so there is no client identity to scope keys by. Clients must generate unguessable keys (UUID v4). Documented limitation.

### 5.4 Retention

- Keys are retained for **24 hours** from creation (a common industry default; comfortably longer than any client retry window).
- Expiry is checked **lazily** when the key is next used: an expired entry is treated as absent and reused in place, under the key's lock, so expiry cannot race with a concurrent request.
- TTL injectable for tests via a `java.time.Clock` bean and a property with a default (`lodge.idempotency.ttl`, default `PT24H`) — no change to `application.properties` required.
- **Limitation:** keys that are never reused stay in memory until restart. A scheduled sweep is a **decision for approval** (§13, D6). At lodge volumes (tens of bookings a day) this is a few kilobytes per day.

### 5.5 Restart and multiple instances

- **Restart:** all keys are lost — but so are all bookings, because the booking store is also in memory. The two stores have the **same durability**, so they cannot disagree: after a restart a retried request with an old key is simply processed as new against an empty schedule. There is **no** guarantee across restarts.
- **Multiple instances:** each JVM has its own key store and its own bookings. There is **no** guarantee across instances. A real deployment would move both into a shared database (unique constraint on the key).

### 5.6 How duplicates are prevented

1. With a key: the key lock makes "look up key → create booking → record key" one atomic step per key, so a retry can only ever see the recorded result.
2. Without a key: the overlap rule (§4) rejects a second booking for the same cabin and dates with 409. Duplicates are impossible either way; the key just turns the confusing 409 into the original 201.

### 5.7 Creation flow

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant BC as BookingController
    participant BS as BookingService
    participant IR as IdempotencyRegistry
    participant CL as CabinLockRegistry
    participant BR as BookingRepository
    participant HR as BookingHistoryRepository

    C->>BC: POST /api/bookings [Idempotency-Key: k]
    BC->>BS: create(request, k)
    alt key present
        BS->>IR: lock entry for k
        IR-->>BS: entry (maybe holding a previous result)
        alt entry has result, same request
            BS-->>BC: stored response (replayed)
            BC-->>C: 201 + same Location + Idempotent-Replayed: true
        else entry has result, different request
            BS-->>C: 409 Conflict (key reuse)
        end
    end
    BS->>CL: lock cabin(request.cabinId)
    BS->>BS: cabin exists? dates valid?
    BS->>BR: findByCabinId → any overlaps()?
    alt overlap
        BS-->>C: 409 Conflict (overlap)
    end
    BS->>BS: price = calculator.priceFor(cabin, dates)
    BS->>BR: save(booking with totalPrice)
    BS->>HR: append CREATED event
    BS->>CL: unlock cabin
    opt key present
        BS->>IR: record (request, response); unlock entry
    end
    BS-->>BC: response
    BC-->>C: 201 Created + Location
```

(Locks are always released in `finally`, including on the error paths shown.)

---

## 6. Concurrency Strategy

### 6.1 The operation that must be atomic

For booking writes, this sequence must behave as **one indivisible step**:

> read the target cabin's current bookings → decide there is no overlap (and the cabin and booking still exist) → write the booking → append the history event

If any other write to the **same cabin** can happen between the read and the write, two overlapping bookings can both pass the check (baseline §7.3 #6). `ConcurrentHashMap` makes each call safe, not the sequence.

Atomic operations:

| Operation | Lock(s) held |
| --- | --- |
| `BookingService.create` | target cabin; the cabin (and its rate) is read **inside** the lock (§8.4) |
| `BookingService.update` | current cabin **and** target cabin (one lock if the same), acquired by read-lock-recheck-retry (§6.5) |
| `BookingService.delete` (cancel) | the booking's **current** cabin, acquired by the same read-lock-recheck-retry procedure as update (§6.5, *Amendment A1*), so it cannot interleave with an update that would resurrect it (baseline §7.3 #2) or proceed under a stale lock |
| `CabinService.update` | that cabin — so a rate change and a booking price calculation for the same cabin are serialised (§6.9, *Amendment A2*) |

In every row, the booking-store mutation **and** its history append both happen while the lock is held (§7.5, *Amendment A3*).

Reads (`list`, `get`, `history`) take **no lock**: they read immutable objects from concurrent maps and may see the state just before or just after a concurrent write, which is acceptable.

### 6.2 Alternatives considered

| Option | Verdict |
| --- | --- |
| `synchronized` on every `BookingService` write method (one global lock) | Correct and very simple. Serialises bookings for **all** cabins; at lodge scale that would actually be fine. Rejected as the primary design only because the requirement asks for per-cabin reasoning and it would hide the cross-cabin (update) case. Kept as the documented fallback. |
| `synchronized (cabinId)` on the `Long` | **Wrong.** `Long` objects are not unique per value (only -128..127 are cached), so two threads can hold "the same" id as different objects and both enter. Also locks on objects other code may lock. |
| `ConcurrentHashMap.compute()` on the booking map | Atomic per **booking id** key, but overlap is a property of the **cabin**, across many keys. Does not fit. |
| Optimistic concurrency (version field + retry) | Suits databases; in memory it adds retry loops and a version field for no benefit. |
| **Per-cabin `ReentrantLock`** in a `ConcurrentHashMap<Long, ReentrantLock>` | **Recommended.** Writes to the same cabin are serialised; different cabins proceed in parallel; locks are explicit and released in `finally`. |

### 6.3 `CabinLockRegistry` (new, `service` package, `@Component`)

- Holds `ConcurrentHashMap<Long, ReentrantLock> locks`.
- `lockFor(cabinId)` = `locks.computeIfAbsent(cabinId, id -> new ReentrantLock())` — `computeIfAbsent` is atomic, so every thread gets the **same** lock object for a cabin.
- One method that runs a piece of work while holding the locks for a set of cabin ids, acquiring them **in ascending id order** and releasing them in reverse order in `finally`.
- Locks are **never removed**: the map is bounded by the number of cabins ever referenced (3 seeded today). Removing them safely would itself need coordination — not worth it.
- `lock()` (no timeout): critical sections are microseconds of in-memory work, so waiting is negligible and a timeout path (and a 503 to define) would be dead code.

**Why a separate class:** it is shared by two services — create/update/delete in `BookingService` and rate-changing updates in `CabinService` (§6.9) — owns one concern (lock lifecycle and ordering), and can be unit-tested for ordering and release. No interface: there is one implementation.

### 6.4 Scenarios

| Scenario | Behaviour |
| --- | --- |
| Two concurrent creates, **same cabin**, overlapping dates | Both ask for cabin N's lock. One wins, checks, saves, unlocks. The other then acquires it, sees the new booking, gets **409**. Exactly one 201. |
| Two concurrent creates, **different cabins** | Different locks → run fully in parallel. No contention. |
| Update within the same cabin | Lock that one cabin; overlap check excludes the booking itself. |
| Update **moving** booking from cabin A to cabin B | Lock **both** A and B (A to keep a concurrent delete/update of this booking out; B to protect the target schedule). |
| Concurrent update and delete of the same booking | Both need the booking's cabin lock → serialised. If delete wins, update re-reads inside the lock, finds nothing → **404** (no resurrection). |
| Delete racing an update that **moves** the booking A → B | Delete reads cabin A and locks A; the move (holding A and B) has meanwhile committed. Delete re-reads under A's lock, sees cabin B, releases A and retries with B. It can never cancel while holding only A's lock (§6.5). |
| `PUT /api/cabins/{id}` changing the rate while a booking for that cabin is being created | Both need the cabin's lock → serialised. The booking is priced either entirely at the old rate (create first) or entirely at the new rate (rate update first) — never a mix, and never at a rate that was already replaced when the price was calculated (§6.9). |

### 6.5 Avoiding deadlock and the "moving booking" race

**Deadlock:** thread 1 moves a booking A→B while thread 2 moves another B→A. If each took its "from" lock first, each would wait for the other forever. Fix: always acquire locks in **ascending cabin id** order (`TreeSet`/sorted list). With a single global order, a cycle of waits is impossible.

**Stale cabin id:** `update` and `delete` must both know the booking's *current* cabin before they can lock it, but that can change between reading and locking. Both use the same **read-lock-recheck-retry** procedure.

Update:

```
loop:
    current  = find(id)                        // 404 if missing
    cabinIds = sorted distinct { current.cabinId, request.cabinId }
    lock all cabinIds (ascending)
    try:
        latest = bookings.findById(id)         // re-read under lock
        if latest is empty           -> 404    // deleted meanwhile
        if latest.cabinId != current.cabinId -> retry loop (after unlock)
        ...checks, overlap (excluding id), price, save, history...
    finally:
        unlock all (reverse order)
```

Delete (cancel) — *Amendment A1*:

```
loop:
    current = find(id)                         // 1. read booking + current cabin id; 404 if missing
    lock current.cabinId                       // 2. acquire that cabin's lock
    try:
        latest = bookings.findById(id)         // 3. re-read under lock
        if latest is empty           -> 404    //    cancelled meanwhile
        if latest.cabinId != current.cabinId   // 4. moved meanwhile: stale lock
            -> retry loop (after unlock)
        bookings.deleteById(id)                // 5. delete active booking and
        history.append(CANCELLED, before = latest) //  append CANCELLED event, both under the correct lock
    finally:
        unlock                                 // 6. always released
```

**Why this prevents cancellation under a stale lock:** a booking's `cabinId` can only change inside an update that holds **both** its old and new cabin locks. So if delete re-reads the booking *while holding cabin X's lock* and sees `cabinId == X`, no update can move it away until delete releases X — the check in step 4 and the delete in step 5 are protected by the lock that actually governs the booking. If the re-read shows a different cabin, the lock delete holds is the wrong one; it does nothing, releases it and starts again with the cabin it just observed. Without the re-check, delete could remove a booking (and write its `CANCELLED` event) while a concurrent update holding the *new* cabin's lock was overlap-checking or re-saving it — exactly the interleaving the locks are meant to exclude.

The `CANCELLED` event's `before` snapshot is taken from `latest` (the re-read under the lock), not from the first unlocked read, so it records the booking as it actually was when cancelled.

In both procedures, the retry can only happen if another thread moved this very booking in the tiny window between the two reads; it terminates as soon as two consecutive reads agree.

**Lock ordering with idempotency:** the key lock (§6.6) is always taken **before** any cabin lock, and no code takes a key lock while holding a cabin lock. One global order → no deadlock between the two kinds of lock.

### 6.6 Idempotency concurrency

`IdempotencyRegistry` (new, `service` package, `@Component`) holds `ConcurrentHashMap<String, Entry>`. `entries.computeIfAbsent(key, k -> new Entry())` atomically gives every request with the same key the **same** `Entry` object; the request then holds that entry's lock for the whole check → create → record sequence. A second request with the same key blocks on that lock, then sees the recorded result. The entry is created empty and filled only on success, so a failed first attempt leaves nothing to compare against (row 4 of §5.3).

### 6.7 Releasing locks safely

Every `lock()` is immediately followed by `try { … } finally { unlock(); }` so exceptions (404, 400, 409, or a bug) can never leave a cabin locked. `ReentrantLock` is used rather than `synchronized` because multiple locks must be acquired in a computed order, which `synchronized` blocks cannot express cleanly for a variable number of locks.

### 6.8 Limits of single-JVM locking

- Locks exist inside one JVM. Two application instances would each have their own locks and could double-book. A real deployment needs the database to enforce it (exclusion constraint on `(cabin_id, daterange)`, or `SELECT … FOR UPDATE` on the cabin row).
- Locks are not persisted; on restart there is nothing to protect anyway (all data is in memory).
- Fairness is not guaranteed (default non-fair `ReentrantLock`); under the expected load this is irrelevant.

### 6.9 Coordinating cabin rate updates with booking pricing — *Amendment A2*

**Problem:** booking creation (and re-pricing updates, D3) calculate the price while holding the cabin lock, but as originally designed `PUT /api/cabins/{id}` did not take that lock. A rate change could therefore land in the middle of a booking's lock-protected section, and "the rate current when the booking was accepted" would be ill-defined.

**Design:**

- `CabinService` receives `CabinLockRegistry` by constructor injection (same registry instance as `BookingService`).
- `CabinService.update(id, request)` runs inside the lock for cabin `id`: existence check (404) → save → return, with the lock released in `finally`. Taking the lock on **every** cabin update covers every update that changes `nightlyRate`; detecting "does this change the rate?" would itself require reading the cabin under the lock, so the unconditional lock is the simpler and equally correct form.
- `BookingService.create` and re-pricing `update` read the `Cabin` (via `cabins.findById`) **inside** the cabin lock and pass that `Cabin` object to `BookingPriceCalculator`. Because `Cabin` is immutable and a rate change replaces the stored object only while holding the same lock, the rate the calculator sees is exactly the rate that is current at the moment the price calculation executes under the lock.
- Result: a rate update and a booking creation for the **same** cabin cannot race past each other — one completes entirely before the other starts. Different cabins are unaffected.
- `CabinService.update` takes a single lock and never holds a key lock or a second cabin lock, so it cannot participate in a deadlock cycle (§6.5).

**Unchanged:** all cabin endpoints, paths, status codes, request/response DTOs and the 404/400 behaviour of `PUT /api/cabins/{id}`. `CabinService.create`, `get`, `list` and **`delete` are not changed** — cabin deletion keeps its current behaviour and remains outside this design (D5 stands as approved; the baseline §7.3 #1 risk of a cabin being deleted during a booking create is unchanged and listed in §12).

---

## 7. Booking History Design

### 7.1 Approach: separate append-only event log

Keep the **active bookings store exactly as it is** and add a second, append-only store of events. Every successful write appends one event.

| Event type | When | `before` | `after` |
| --- | --- | --- | --- |
| `CREATED` | successful POST (not on replay) | `null` | booking as stored |
| `UPDATED` | successful PUT | booking before the change | booking after the change |
| `CANCELLED` | successful DELETE | booking as it was | `null` |

```mermaid
stateDiagram-v2
    [*] --> Active: CREATED
    Active --> Active: UPDATED (before → after)
    Active --> Cancelled: CANCELLED
    Cancelled --> [*]
    note right of Cancelled
        Removed from the active store:
        GET /api/bookings/{id} → 404
        not in GET /api/bookings
        still visible in /history
    end note
```

### 7.2 Model

- `BookingEventType` enum: `CREATED, UPDATED, CANCELLED`.
- `BookingEvent` record (`model` package): `Long eventId, Long bookingId, BookingEventType type, Instant occurredAt, Booking before, Booking after`. Storing whole immutable `Booking` snapshots captures **every previous value** (including the agreed price) without field-by-field diff logic. Because `Booking` is immutable, sharing the snapshot object is safe.
- `BookingHistoryRepository` (`repository` package): `ConcurrentHashMap<Long, List<BookingEvent>>` keyed by booking id, values `CopyOnWriteArrayList` (writes are rare, reads iterate safely), event ids from an `AtomicLong`. Methods: `append(event)`, `findByBookingId(id)` returning an unmodifiable copy in insertion (chronological) order.
- Appends happen **inside the cabin lock** in the same atomic step as the booking write, so the log order matches the order of changes for that booking. See §7.5 for what "same atomic step" does and does not guarantee.
- Timestamps from an injected `Clock` (deterministic in tests).

### 7.3 Exposure: recommend a read-only endpoint

`GET /api/bookings/{id}/history` → `200 BookingEventResponse[]`, oldest first.

`BookingEventResponse` record: `eventId, bookingId, type, occurredAt, before (BookingResponse|null), after (BookingResponse|null)` — reusing `BookingResponse` keeps the snapshot format identical to the main API.

| Case | Response |
| --- | --- |
| Booking created through the API, any state (active or cancelled) | 200 with its events |
| Seeded booking (ids 1, 2) never changed | 200 `[]` — seeds are created in the repository constructor, not through the service, so they have no `CREATED` event (documented limitation; D4 asks whether to seed one) |
| Id never existed (not active, no events) | 404 `"Booking {id} not found"` |

**Why an endpoint rather than internal-only:** the requirement is that *disputed stays can be reconstructed* — by the front desk, through the API they already use. Internal-only history would be unreachable by users and testable only by reaching into repositories. A new sub-resource path is purely additive and read-only, so it cannot break existing clients.

### 7.4 Coexistence with the existing API

- `DELETE /api/bookings/{id}` still **removes** the booking from the active store → `GET /api/bookings/{id}` returns **404** and lists exclude it (`deletesABooking`, `listsBookings` unchanged).
- **Soft delete (status column on `Booking`) was considered and rejected:** every existing read path would need a filter, and a missed filter would leak cancelled bookings into lists and break `listsBookings`. The separate log keeps the active-booking code paths untouched.
- Booking ids are still allocated only by `BookingRepository`; the history store has its own event-id sequence, so seeded ids and the next id (3) are unchanged.
- Idempotent replays write **no** event (nothing changed).

### 7.5 Consistency between bookings and history — *Amendment A3*

**What it is:** `BookingRepository` and `BookingHistoryRepository` are two separate in-memory maps. Writing a booking and appending its event are **two separate operations**. There is no database and no transaction: nothing makes them commit or roll back together, and nothing survives a restart.

**What the design guarantees:**

1. **Both writes happen while holding the relevant cabin lock(s)** (§6.1) — for create, update and cancel. No other booking write for that cabin can run between them, so other writers never interleave with a half-finished pair. (Reads take no lock and may briefly observe the booking change before its event appears; that is acceptable for a read-only history view.)
2. **All fallible business work happens before the first write.** Validation, existence checks, overlap check, price calculation, the new `Booking`, the `before` snapshot and the event timestamp are all prepared first. The booking write and the history append are the **last two steps** in the locked section, leaving the smallest possible window between them. (For update and cancel the whole `BookingEvent` is built before the write. For create, the booking id is assigned by `BookingRepository.save`, so the `CREATED` event is built from the saved booking immediately after the save — creating a record object, which cannot fail except on `OutOfMemoryError`.)
3. **No false success.** If the history append throws, the exception propagates out of `BookingService`. The service does **not** return a result, the controller does **not** send 201/200/204, and — for `POST` with an `Idempotency-Key` — the key is **not** recorded (§5.3 row 4), because recording happens only after the service returns successfully. The client receives an error (500; its body is Spring's default, since a catch-all handler is outside the approved scope — D8).
4. **Locks are still released** in `finally` (§6.7), so a failed append cannot leave a cabin locked.

**What it does not guarantee (stated honestly):**

- There is **no rollback and no durability**. The design does not claim database-style atomicity. If the booking write succeeds and the history append then fails, the booking change **remains** in the active store without its history event: booking state and history are then **inconsistent**, and the client was told the request failed even though the booking change took effect.
- Consequences in that rare case: a retried `POST` (with or without the same key) would most likely receive **409 overlap** against the booking that was actually created; a dispute about that booking would lack the missing event.
- Removing this window would require explicit recovery logic (e.g. a compensating action that restores the previous booking-store state from the `before` snapshot), which itself could fail. That is **not** part of this design; it is listed as a limitation in §12 rather than introduced as unrequested scope.
- In practice, an in-memory `CopyOnWriteArrayList.add` / `ConcurrentHashMap.computeIfAbsent` fails only on a programming error (e.g. a `null` that slipped through) or `OutOfMemoryError`. Guarantee 2 makes such errors surface before the booking write wherever possible, but cannot rule them out entirely. Tests T36–T37 (§11.2) verify the "no false success" behaviour.

No transaction framework (Spring `@Transactional`, JTA) or persistence technology is introduced: with no transactional resource behind the maps, they would provide no real rollback and would only suggest guarantees that do not exist.

---

## 8. Pricing Design

### 8.1 Decision

Capture the **agreed total price** on the booking at the moment it is created (and re-priced only when its cabin or dates change), computed by one small calculator class.

### 8.2 Model and DTO changes

| Class | Change | Notes |
| --- | --- | --- |
| `Booking` | add `BigDecimal totalPrice` (final, constructor arg, getter) | Stored, never recomputed on read. Immutable like the rest. |
| `BookingResponse` | add `int nights`, `BigDecimal totalPrice` | `nights` derived (`ChronoUnit.DAYS.between(checkIn, checkOut)`), not stored. |
| `BookingRequest` | **no change** | Clients never send a price; the server decides it. |
| `Cabin`, `CabinRequest`, `CabinResponse` | **no change** | `nightlyRate` stays the base rate. |
| `BookingRepository` constructor seeds | add prices: booking 1 = 3 × 900.00 = **2700.00**; booking 2 = 2 × 650.00 = **1300.00** | Ids and order unchanged. |

**Why store only `totalPrice` (not a single `nightlyRate` on the booking):** once seasonal pricing exists, a stay crossing into high season has *different* rates per night, so one "nightly rate" field would become misleading. The total is the figure that is agreed and disputed. (A per-night breakdown can be added later as an additional field if disputes need it — §13 D7.)

### 8.3 `BookingPriceCalculator` (new, `service` package, `@Component`)

```text
BigDecimal priceFor(Cabin cabin, LocalDate checkIn, LocalDate checkOut)
    = sum over each night d in [checkIn, checkOut) of rateFor(cabin, d)
      scaled to 2 decimal places (HALF_UP)

private BigDecimal rateFor(Cabin cabin, LocalDate night)
    = cabin.getNightlyRate()          // today: flat rate
```

- Today the result equals `nightlyRate × nights`.
- Seasonal pricing later = change **only** `rateFor` (e.g. look up a season table). No change to `BookingService`, models or API. That is the single, concrete extension point — no `PricingStrategy` interface, no factory, because there is exactly one pricing policy.
- Iterating per night (instead of multiplying) is deliberate: it is the shape seasonal pricing needs, and stays are a handful of nights, so cost is trivial.
- Separate class because it is a distinct business concept, is unit-testable without Spring, and is the place reviewers will look for "where does pricing change".

### 8.4 When price is (re)calculated

| Event | Price |
| --- | --- |
| Create | Calculated from the cabin's **current** rate: the `Cabin` is read and priced **inside** the cabin lock, and rate updates take the same lock (§6.9), so the booking captures the rate that is current when its price calculation executes under the lock. |
| Update changing `cabinId`, `checkIn` or `checkOut` | **Recalculated** at the current rate — it is a different stay. *(Decision D3.)* |
| Update changing only `guests`, `guestName` or `phone` | **Kept** — the agreed price stands. |
| Cabin rate changed via `PUT /api/cabins/{id}` | Existing bookings **unchanged** (they store their own `totalPrice`). The rate update holds the cabin lock, so it is ordered strictly before or after any concurrent booking pricing for that cabin (§6.9). |
| Replay | Original response returned verbatim. |

### 8.5 Compatibility

Adding JSON fields is backward compatible for tolerant readers (the norm; existing tests use `jsonPath` on specific fields and ignore extras). A client that rejects unknown properties would break — flagged in §10.3. No currency field is added: the API has never had one and all rates are implicitly in the lodge's local currency.

---

## 9. HTTP Status and Error Contract

### 9.1 Status contract

| Situation | Status | Body |
| --- | --- | --- |
| Booking created | **201 Created** + `Location: /api/bookings/{id}` | `BookingResponse` |
| Booking creation replayed (same key, same payload) | **201 Created** + same `Location` + `Idempotent-Replayed: true` | original `BookingResponse` |
| Booking updated | **200 OK** | `BookingResponse` |
| Booking cancelled | **204 No Content** | — |
| History read | **200 OK** | `BookingEventResponse[]` |
| Bean Validation failure | **400** | `ApiError`, `message: "Invalid request"`, `fields: {field: message}` |
| Check-out not after check-in | **400** | `ApiError`, `fields: {}` |
| Malformed JSON / unparseable date | **400** | `ApiError`, `message: "Malformed request body"`, `fields: {}` *(new handler)* |
| Wrong type in path/query (e.g. `/api/bookings/abc`) | **400** | `ApiError`, `message: "Invalid value 'abc' for parameter 'id'"`, `fields: {}` *(new handler)* |
| Blank / oversized `Idempotency-Key` | **400** | `ApiError` |
| Unknown booking or cabin | **404** | `ApiError` |
| Overlapping booking (create or update) | **409 Conflict** | `ApiError`, e.g. `"Cabin 2 is already booked from 2026-12-20 to 2026-12-23"` |
| Idempotency key reused with different payload | **409 Conflict** | `ApiError`, `"Idempotency-Key has already been used with a different request"` |

### 9.2 Preserving `ApiError`

- The `ApiError` record and its field names `{timestamp, status, error, message, fields}` are **unchanged**.
- New `ConflictException extends RuntimeException` (in `exception/`, same style as the existing two) → new `@ExceptionHandler` method using the existing private `build(...)` with `HttpStatus.CONFLICT` and `Map.of()` fields.
- New handlers for `HttpMessageNotReadableException` and `MethodArgumentTypeMismatchException` reuse `build(...)` with 400.
- `fields` stays reserved for **request-field** validation errors. The overlapping booking's dates go in `message`, not `fields`, so clients do not mistake a conflict for a validation error.
- Overlap messages identify the conflicting dates but **not** the other guest's name or phone (privacy).
- Not changed: unknown routes (404) and unsupported methods (405) keep Spring's default body. They are routing errors outside the booking contract; unifying them is optional (§13 D8).

### 9.3 Why 409 for both conflicts

409 means "the request is well-formed, but conflicts with the current state of the resource". Overlap: the cabin's schedule. Key reuse: the stored state of that key. (The IETF idempotency draft suggests 422 for key reuse; the lab brief specifies 409, which is also defensible.) A 400 would wrongly tell the client its request is malformed.

---

## 10. Backward Compatibility

### 10.1 Must remain identical

| Item | Guarantee |
| --- | --- |
| Paths & methods | All 10 existing endpoint/method pairs unchanged. |
| Success statuses | POST 201, GET 200, PUT 200, DELETE 204. |
| `Location` header | Still `{request URI}/{id}` from `ServletUriComponentsBuilder.fromCurrentRequest()`. Replays return the same value. |
| Field names | `BookingResponse`: `id, cabinId, checkIn, checkOut, guests, guestName, phone` (+ new fields). `CabinResponse`, `CabinRequest`, `BookingRequest` unchanged. |
| Date format | ISO `yyyy-MM-dd`. |
| Booking lists | Only active bookings, sorted by id; `?cabinId=` filter; unknown cabin → `[]`. Cancelled bookings never appear. |
| GET after DELETE | 404. |
| Cabin CRUD | Unchanged contract (W2 left as is per D5). `PUT /api/cabins/{id}` now takes the cabin lock internally (§6.9); paths, statuses and bodies are identical. |
| Error body | `ApiError` shape and `fields` keys. |
| Seeded data & ids | Cabins 1–3, bookings 1–2, next booking id 3, next cabin id 4. Replays and failed requests do not consume booking ids (id allocated only at `save`). |
| Requests without `Idempotency-Key` | Accepted exactly as before. |

### 10.2 Existing tests — expected result after Phase 2

All **14 must pass unmodified**. Checked against the seed data:

| Test | Why it still passes |
| --- | --- |
| `createsABooking` | Cabin 3 has no seeded bookings → no overlap → 201, `Location …/3`. Extra response fields ignored. |
| `updatesABooking` | Moves booking 2 from cabin 1 to cabin 3 (2027-01-08→11): no overlap in cabin 3; locks 1 and 3 in order → 200. |
| `refusesACheckOutThatIsNotAfterCheckIn` | Date check (400) runs before overlap check. |
| `refusesABookingForAnUnknownCabin` | Cabin check (404) unchanged. |
| `rejectsAnInvalidBooking` | Bean Validation unchanged. |
| `deletesABooking` | Still removed from active store → 204 then 404. |
| `listsBookings`, `listsBookingsForACabin`, `getsABooking` | Active store untouched; history is separate. |
| All 5 `CabinApiTest` | No cabin changes. |

### 10.3 Behaviour changes to be aware of (intentional)

1. A request that **overlaps** an existing booking now gets **409** instead of 201 — that is requirement R1. This includes a client that blindly retries an identical POST *without* a key.
2. `BookingResponse` has two extra fields. Safe for tolerant JSON readers; a strict client configured to fail on unknown properties would need updating.
3. Malformed JSON and type-mismatch 400 responses change body shape (gain `message`/`fields`, lose `path`). Status is unchanged and no existing test asserts these bodies.

---

## 11. Testing Strategy

### 11.1 Levels

| Level | What | Tools | Speed |
| --- | --- | --- | --- |
| **Unit** | Pure logic with no Spring context: `Booking.overlaps`, `BookingPriceCalculator`, `CabinLockRegistry` ordering/release, `IdempotencyRegistry` expiry, `BookingHistoryRepository` ordering | JUnit 5 + AssertJ, fixed `Clock` | ms |
| **Service-level concurrency** | `BookingService` wired with **real** repositories (plain `new`, no Spring) hit by many threads | `ExecutorService`, `CountDownLatch` start gate | < 1 s |
| **Integration (MockMvc)** | HTTP contract: statuses, headers, bodies, error shape | Existing `@SpringBootTest` + `@AutoConfigureMockMvc` style | seconds |
| **Integration (real HTTP)** | One end-to-end concurrent test over a real port | `@SpringBootTest(webEnvironment = RANDOM_PORT)` + **REST Assured** (already a test dependency, currently unused — W14) | seconds |
| **Regression** | Existing 14 tests, unmodified | as-is | — |

New tests go in **new test classes**; existing test files are not edited. Proposed classes: `BookingOverlapTest` (unit), `BookingPriceCalculatorTest` (unit), `IdempotencyRegistryTest` (unit), `CabinLockRegistryTest` (unit), `BookingServiceConcurrencyTest` (service), `BookingConflictApiTest`, `BookingIdempotencyApiTest`, `BookingHistoryApiTest`, `BookingPricingApiTest`, `ErrorContractApiTest` (MockMvc), `ConcurrentBookingHttpTest` (real HTTP).

### 11.2 Test plan

| # | Area | Scenario | Level | Expected |
| --- | --- | --- | --- | --- |
| T1 | Overlap | Every row of the §4.4 table | Unit | `overlaps` true/false as listed |
| T2 | Overlap | POST inside / start / end / surround / identical to booking 1 on cabin 2 | MockMvc | 409, `ApiError`, `status: 409`, booking count unchanged |
| T3 | Adjacent | POST cabin 2 `12-23→12-25` and `12-17→12-20` | MockMvc | 201 each |
| T4 | Different cabin | POST cabin 3 same dates as booking 1 | MockMvc | 201 |
| T5 | Update conflict | Create B on cabin 2 (12-23→25); PUT B to 12-22→25 | MockMvc | 409; GET B shows **old** dates; no `UPDATED` event |
| T6 | Update self | PUT booking 1 to 12-20→12-24 (extends itself) | MockMvc | 200 |
| T7 | Update move | PUT booking 1 to cabin 1 overlapping booking 2 (12-27→29) | MockMvc | 409 |
| T8 | Idempotency | Same key + same body twice | MockMvc | both 201, same `Location`/`id`; 2nd has `Idempotent-Replayed: true`; list length +1 only |
| T9 | Idempotency | Same key, different body | MockMvc | 2nd → 409 key-reuse message |
| T10 | Idempotency | First attempt with key fails (unknown cabin, 404); retry same key with valid body | MockMvc | 201 (failed attempts not stored) |
| T11 | Idempotency | No key, identical body twice (non-overlapping cabin) | MockMvc | 201 then **409 overlap** |
| T12 | Idempotency | Blank key | MockMvc | 400 |
| T13 | Idempotency | Entry older than TTL is treated as new | Unit (fixed `Clock`) | processed again |
| T14 | Concurrent same key | 20 threads, same key + body | Service & real HTTP | exactly 1 booking created; all 20 responses carry the same id |
| T15 | Concurrent overlap | 20 threads, different keys/no key, overlapping dates on one cabin | Service & real HTTP | exactly 1 success, 19 × 409; final store has 1 new booking |
| T16 | Concurrent different cabins | Threads booking cabins 1, 2, 3 on non-conflicting dates | Service | all succeed |
| T17 | Deadlock | Threads repeatedly moving bookings A→B and B→A | Service | completes within timeout (e.g. `assertTimeoutPreemptively`) |
| T18 | Update vs delete race | Concurrent PUT and DELETE of same booking | Service | final state consistent: either deleted (PUT got 404) or updated then deleted; never "deleted then reappears" |
| T19 | History | Create → update → delete; GET history | MockMvc | 3 events in order; `before`/`after` correct; timestamps non-decreasing |
| T20 | History | GET `/api/bookings/{id}` after delete | MockMvc | 404, but `/history` → 200 |
| T21 | History | Lists after delete | MockMvc | booking absent from `GET /api/bookings` |
| T22 | History | Unknown id | MockMvc | 404 |
| T23 | History | Replay creates no extra event | MockMvc | 1 `CREATED` event |
| T24 | Pricing | Calculator: 3 nights × 900.00 = 2700.00; scale 2 | Unit | exact `BigDecimal` |
| T25 | Pricing | POST returns `nights` and `totalPrice` | MockMvc | correct values |
| T26 | Price preservation | Create booking; PUT cabin with new rate; GET booking | MockMvc | `totalPrice` unchanged |
| T27 | Re-pricing | PUT booking changing dates → new total; PUT changing only phone → total unchanged | MockMvc | per §8.4 |
| T28 | Error contract | 404, 400 validation, 400 date rule, 409 all have `timestamp,status,error,message,fields` | MockMvc | consistent shape |
| T29 | Malformed JSON | `{bad json`, bad date `20-12-2026`, `/api/bookings/abc` | MockMvc | 400 `ApiError` with `message` |
| T30 | Regression | Existing 14 tests | as-is | all green, unmodified |
| T31 | Regression gaps | GET cabin by id 200/404; PUT/DELETE unknown ids → 404; `?cabinId=99` → `[]` | MockMvc | as baseline §5 |
| T32 | Delete vs move (A1) | Concurrent DELETE of a booking and PUT moving it A → B, repeated | Service | DELETE either cancels it (exactly one `CANCELLED` event whose `before` shows the cabin it was really in) or the PUT gets 404; booking never left active after a 204; no deadlock |
| T33 | Delete retry (A1) | Lock registry/test hook moves the booking between delete's first read and lock acquisition | Unit/service | delete releases the stale lock, retries, cancels under the new cabin's lock |
| T34 | Rate vs create (A2) | Concurrent `PUT /api/cabins/{id}` (900.00 → 1000.00) and booking creates on that cabin, repeated | Service | every booking's `totalPrice` = nights × 900.00 **or** nights × 1000.00 — never anything else |
| T35 | Cabin contract (A2) | `PUT /api/cabins/{id}` after the change | MockMvc | same statuses and body as before (existing `updatesACabin` still green) |
| T36 | No false success (A3) | `BookingService` built with a `BookingHistoryRepository` test subclass whose `append` throws | Service | exception propagates; no `BookingResponse` returned; cabin lock released (a following create on that cabin completes) |
| T37 | No false success with key (A3) | Same failing history store, `POST` with `Idempotency-Key` | Service | key **not** recorded; documents the known inconsistency (booking present, no event) as the expected limitation |

Concurrency tests use a `CountDownLatch` so all threads start together, assert on **final state** (counts in the store), not on timing, and are repeated (e.g. `@RepeatedTest(20)`) to make a race likely to surface if the locking were missing.

---

## 12. Trade-offs and Limitations

| Decision | Benefit | Cost / limitation |
| --- | --- | --- |
| Per-cabin locks | Parallelism across cabins; explicit atomic section | More code than one `synchronized`; single JVM only |
| Ascending lock order | Deadlock-free updates across cabins | Re-read/retry loop needed when the booking's cabin is unknown until read |
| Idempotency via optional header | Explicit, standard, backward compatible | Clients must opt in; global key scope (no auth); in memory; lazy expiry lets unused keys accumulate until restart |
| Store successes only | Clients can retry after fixing errors | A retried failing request is re-evaluated (may now succeed) — intended, but differs from "replay every response" APIs |
| Replay returns original snapshot | Deterministic retries | Does not reflect later updates/cancellation |
| Separate history log | Zero change to active-booking reads; full snapshots | Data duplicated per event; seeded bookings lack a `CREATED` event |
| Store `totalPrice` only | Correct under future seasonal pricing; simple | No per-night breakdown yet |
| Re-price on date/cabin change | Price always matches the stay | Guest could dispute a changed price — history keeps the old one |
| No interfaces | Less indirection, easier to read and defend | Swapping to a database later means editing the concrete repositories (acceptable, small) |
| Everything in memory | Matches existing system | No durability, no multi-instance guarantees — stated, not hidden |
| Delete uses read-lock-recheck-retry (A1) | Cancellation always runs under the lock that governs the booking | Small retry loop in `delete`; same pattern as update |
| Cabin update takes the cabin lock (A2) | Rate changes and booking pricing for a cabin are strictly ordered | `CabinService` gains one constructor dependency; a cabin PUT briefly waits behind an in-progress booking write for that cabin |
| Booking write + history append under one lock, no rollback (A3) | Simple; no fake transactional guarantees | If the append fails after the booking write, booking state and history stay **inconsistent** and the client sees an error although the change took effect; no compensating action is designed |
| Cabin delete still unlocked (D5 unchanged) | No change to approved scope | A cabin deleted during a booking create can still leave an orphan booking (baseline §7.3 #1, W2) |

---

## 13. Decisions Requiring User Approval

**Outcome (2026-12-19):** all twelve decisions below were **approved as recommended**. The "Recommendation" column is therefore the agreed decision for Phase 2.

| ID | Decision | Recommendation (approved) |
| --- | --- | --- |
| **D1** | Half-open `[checkIn, checkOut)` overlap rule; adjacent stays allowed | **Approve** |
| **D2** | Optional `Idempotency-Key` on `POST /api/bookings` only; 24 h retention; successes stored only; replay = original 201 + `Idempotent-Replayed: true`; key reuse with different body = 409 | **Approve** |
| **D3** | Re-price on update only when cabin or dates change | **Approve** |
| **D4** | Seeded bookings 1–2: no `CREATED` history event (history `[]`), vs. seeding one | **Leave without events** (simpler; seeds are demo data) |
| **D5** | Cabin deletion with active bookings (W2): keep current behaviour vs. 409 | **Keep current behaviour in Phase 2** (not a stated requirement, changes existing behaviour); revisit separately |
| **D6** | Idempotency key cleanup: lazy expiry only vs. add a scheduled sweep (`@EnableScheduling`) | **Lazy only**, documented limitation |
| **D7** | Per-night price breakdown on bookings | **Defer** until seasonal pricing exists |
| **D8** | Also unify 404-unknown-route / 405 into `ApiError` | **Defer** (outside booking contract) |
| **D9** | Expose history via `GET /api/bookings/{id}/history` vs. internal-only | **Expose** (read-only, additive) |
| **D10** | New classes: `ConflictException`, `BookingEvent`, `BookingEventType`, `BookingHistoryRepository`, `BookingEventResponse`, `BookingPriceCalculator`, `CabinLockRegistry`, `IdempotencyRegistry`, a `Clock` bean config | **Approve** — each has a single job and a concrete reason (§5–§8) |
| **D11** | Use REST Assured (already declared) for one real-HTTP concurrency test | **Approve** — no new dependency |
| **D12** | Tooling before Phase 2: `git init` + baseline commit; Maven wrapper or Maven on PATH | **Strongly recommended** |

### Appendix A — Proposed class changes at a glance

```mermaid
classDiagram
    direction LR
    class BookingController {
        +create(request, idempotencyKey?) 201
        +history(id) 200 «new»
    }
    class BookingService {
        +create(request, key)
        +update(id, request)
        +delete(id)
        +history(id) «new»
    }
    class CabinLockRegistry {
        «new»
        -Map~Long, ReentrantLock~ locks
        +withCabinLocks(ids, work)
    }
    class IdempotencyRegistry {
        «new»
        -Map~String, Entry~ entries
    }
    class BookingPriceCalculator {
        «new»
        +priceFor(cabin, in, out)
    }
    class BookingRepository
    class CabinRepository
    class BookingHistoryRepository {
        «new»
        -Map~Long, List~BookingEvent~~ events
    }
    class Booking {
        +BigDecimal totalPrice «new»
        +overlaps(in, out) «new»
    }
    class BookingEvent {
        «new record»
        eventId, bookingId, type, occurredAt, before, after
    }
    class GlobalExceptionHandler {
        +conflict() 409 «new»
        +unreadable() 400 «new»
        +typeMismatch() 400 «new»
    }

    BookingController --> BookingService
    BookingService --> BookingRepository
    BookingService --> CabinRepository
    BookingService --> BookingHistoryRepository
    BookingService --> CabinLockRegistry
    BookingService --> IdempotencyRegistry
    BookingService --> BookingPriceCalculator
    CabinService --> CabinRepository
    CabinService --> CabinLockRegistry
    BookingRepository --> Booking
    BookingHistoryRepository --> BookingEvent
```

| Existing class | Planned change |
| --- | --- |
| `Booking` | + `totalPrice`, + `overlaps(LocalDate, LocalDate)` |
| `BookingResponse` | + `nights`, + `totalPrice` |
| `BookingRepository` | seeds include prices; `save` copies `totalPrice` |
| `BookingService` | locking, overlap check, pricing, history, idempotency, `history(id)`; constructor gains new collaborators (constructor injection) |
| `BookingController` | optional `@RequestHeader("Idempotency-Key")` on POST; `Idempotent-Replayed` header on replay; `GET /{id}/history`. To know whether to add the replay header, `create` returns a small nested record `BookingService.CreateResult(BookingResponse booking, boolean replayed)` |
| `GlobalExceptionHandler` | + 409, + malformed JSON, + type mismatch handlers |
| `CabinService` | constructor gains `CabinLockRegistry`; `update` runs under the cabin lock (§6.9). `create`, `get`, `list`, `delete` unchanged |
| `CabinController`, `CabinRepository`, cabin DTOs | **no change** |
| `pom.xml`, `application.properties` | **no change** |
| Existing tests | **no change** |

### Appendix B — Phase 2 implementation notes (2026-12-20)

Implemented on branch `phase-2-booking-api`. D1–D12 and amendments A1–A3 are implemented as approved. Where the design left detail open, the implementation chose:

| Topic | Design wording | As implemented | Why |
| --- | --- | --- | --- |
| Create result type | nested `BookingService.CreateResult` | top-level record `service.CreateBookingResult(booking, replayed)` | shared by `BookingService`, `IdempotencyRegistry` and `BookingController`; a nested type would make the registry depend on the service |
| Per-key coordination | "the entry's lock" | the entry object's monitor (`synchronized (entry)`) | one private object, one critical section: `synchronized` is the simplest correct form; key is still always taken before any cabin lock |
| Lock map bound | locks never removed (§6.3) | cabin existence is checked **before** locking (and re-checked under the lock) in booking create/update and `CabinService.update` | stops arbitrary client-supplied cabin ids from creating locks, so the map stays bounded by real cabins |
| Domain helpers | — | `Booking.getNights()`, `withId(..)`, `isSameStayAs(..)` | keep the nights rule, id assignment and the D3 re-price test in one place |
| Event construction (A3) | event prepared before the write | for update/cancel the snapshots and timestamp are prepared first; the repository builds the `BookingEvent` record (assigning its id) inside `append` | event ids come from the history repository's own sequence |
| Cabin OpenAPI | Appendix A: `CabinController` no change | annotations only: real 201/204/404 statuses documented (fixes W10); behaviour unchanged | the generated contract was wrong for cabins too |
| Concurrent duplicate DELETE | — | now one 204 and one 404 (re-read under the lock) instead of possibly two 204s | consequence of A1; sequential behaviour unchanged |
| Unexpected errors | D8 deferred | still Spring's default 500 body | as approved |

Verification: see the Phase 2 report — full suite 384 test runs (14 original unchanged), concurrency suites repeated, and mutation checks showing the concurrency tests fail when locking or the A1 re-check is removed.
