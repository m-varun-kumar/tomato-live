# Architecture

One Spring Boot deployable with controller, service and repository layers.

## Diagram

```mermaid
flowchart LR
  C[Customer / Restaurant / Rider] --> API[REST API]
  P[Payment provider] -->|signed webhook| API
  API --> DB[(MySQL)]
  API -->|order id after commit| K[[Kafka order-ready]]
  K --> W[Dispatch worker]
  S[5 s scheduler] --> O[Offer service]
  W --> O
  O --> DB
  API -->|SSE| C
  API -->|support question| AI[Groq model]
  AI -->|tool call| API
```

## Data model

```mermaid
erDiagram
  RIDER ||--o{ FOOD_ORDER : carries
  FOOD_ORDER ||--o{ RIDER_OFFER : has
  RIDER ||--o{ RIDER_OFFER : receives
```

- Order: status, payment status, total, location, unique idempotency key, rider.
- Rider: location, capacity, active orders, availability.
- Rider offer: order, rider, status, expiry.
- Processed payment event: provider event id.

## Correctness

- Acceptance locks and reloads the order, then the rider, and rechecks both.
- A rider over capacity is rejected. An order with a rider cannot be accepted again.
- A late accept is rejected because the offer has expired.
- The scheduler re-offers `READY` orders without a rider, which also recovers missed Kafka events.
- Cancellation before pickup releases rider capacity.

## Complexity (excluding database and network cost)

A = available riders, H = offers for an order, W = waiting orders.

- Nearest rider: O(A) time, O(A) memory to load riders.
- Offer creation: O(H + A).
- Scheduler pass: O(W x (H + A)).
- A location ping updates one rider, then scans that rider's orders to push updates.

50,000 orders per day averages 0.6 per second. Peak load has not been tested.

## Trade-offs and next steps

- MySQL plus a linear scan is simple. Redis GEO would scale location writes and nearest queries.
- Publishing after commit can still lose an event; the scheduler covers this. A transactional outbox is stronger.
- SSE emitters are held in memory, so only one instance is supported.
- No authentication, offline detection, dead-letter topic or multi-instance scheduler lock yet.
