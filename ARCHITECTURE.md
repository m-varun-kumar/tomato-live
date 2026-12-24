# Tomato Live --- Architecture and Complexity Analysis

## 1. System overview

Tomato Live is a Java 21 / Spring Boot backend that coordinates order
lifecycle changes, rider capacity, asynchronous dispatch, and live
tracking.

### Components

-   **OrderController / RiderController** --- HTTP boundary for client
    requests.
-   **OrderService** --- order creation, lifecycle validation,
    assignment, delivery, and tracking calculations.
-   **RiderService** --- rider registration, availability/capacity
    checks, nearest-rider selection, location changes, and active-order
    recalculation.
-   **Spring Data repositories** --- database reads/writes and
    transactional locking.
-   **DispatchEventProducer** --- publishes an order ID to Kafka topic
    `order-ready`.
-   **DispatchWorker** --- consumes `order-ready` messages and invokes
    assignment.
-   **TrackingService** --- manages SSE emitters and broadcasts tracking
    updates.
-   **MySQL** --- persistent order and rider state.
-   **Apache Kafka** --- asynchronous dispatch event transport.

## 2. High-level flow

``` mermaid
flowchart TD
    Client[Client / Postman] --> API[Spring Boot REST Controllers]
    API --> OS[OrderService]
    API --> RS[RiderService]
    OS --> OR[(Order Repository)]
    RS --> RR[(Rider Repository)]
    OR --> DB[(MySQL)]
    RR --> DB
    OS --> Producer[DispatchEventProducer]
    Producer --> Topic[[Kafka: order-ready]]
    Topic --> Worker[DispatchWorker]
    Worker --> OS
    RS --> TS[TrackingService]
    TS --> SSE[Connected SSE Clients]
```

## 3. Order-ready dispatch sequence

1.  A client creates an order. Its initial status is `PLACED`.
2.  The client moves it to `PREPARING`.
3.  The client requests the `READY` transition.
4.  The service validates the transition and persists the ready order.
5.  The producer publishes the order ID to Kafka topic `order-ready`.
6.  `DispatchWorker` consumes the message and calls the assignment
    service.
7.  The assignment service locks/reloads the order, checks that it is
    eligible, and returns the existing assignment if already assigned.
8.  It repeatedly considers the nearest available candidate,
    locks/rechecks the rider, and checks capacity/availability before
    updating the rider and order.
9.  The order becomes `ASSIGNED` and the rider's active-order count is
    incremented.

**Important reliability note:** if the database commit succeeds but
Kafka publishing fails, the order can remain `READY` without an
automatic dispatch event. A production-grade improvement is the
transactional outbox pattern plus retries/dead-letter handling. Kafka
delivery and database updates are separate systems, so they are not one
atomic transaction.

## 4. Rider-selection algorithm

For an order, the service considers available riders with valid
coordinates and remaining capacity. It calculates geographic distance
using the Haversine formula and retains the nearest eligible candidate.
During assignment, the selected rider is locked and its
availability/capacity is rechecked. If the candidate is no longer
eligible, the algorithm excludes it and considers another candidate.

### Pseudocode

``` text
nearest = none
nearestDistance = infinity

for each rider:
    if rider is available
       and activeOrders < capacity
       and coordinates are valid
       and rider is not excluded:
        distance = haversine(order.location, rider.location)
        if distance < nearestDistance:
            nearest = rider
            nearestDistance = distance

return nearest
```

## 5. Complexity analysis

Let:

-   `R` = number of riders returned/considered by the candidate query.
-   `A` = number of orders assigned to a rider when that rider's
    location changes.
-   `S` = number of active SSE subscribers to receive a particular
    update.
-   `E` = number of orders returned by a list endpoint.

The estimates below describe application-level algorithmic work.
Database query, network, transaction-lock wait, and serialization costs
are additional.

  -------------------------------------------------------------------------------------
  Operation /          Time complexity       Auxiliary space Explanation
  algorithm
  --------------- -------------------- --------------------- --------------------------
  Nearest                       `O(R)`                `O(1)` Scan candidates and retain
  eligible rider                                             only the best
  selection                                                  distance/candidate.

  Haversine                     `O(1)`                `O(1)` Fixed number of arithmetic
  distance for                                               operations and
  one order/rider                                            trigonometric functions.
  pair

  Estimated                     `O(1)`                `O(1)` Constant-time arithmetic
  delivery                                                   and rounding.
  minutes from
  distance

  Single order      `O(1)` application                `O(1)` Apart from database
  status                          work                       access/locking and event
  transition                                                 publication.

  Assign one      Up to `O((K+1)R)` in    `O(R)` if excluded Each retry can perform
  order, with `K` a simple upper bound  rider IDs are stored another candidate
  invalidated                                                scan/query; a single
  candidates                                                 selection pass is `O(R)`.
  retried                                                    Database locks add
                                                             latency.

  List orders          `O(E)` response                `O(E)` Every returned entity must
                            processing                       be
                                                             materialized/serialized.

  Recalculate one             `O(E_r)` Depends on repository `E_r` is the number of
  rider's                                     implementation orders queried for that
  active-order                                               rider and inspected to
  count                                                      count active statuses.

  Rider location      `O(A + S_total)`      `O(A + S_total)` Update processing visits
  update                                 transient/reference assigned orders and emits
                                                        work events to the matching
                                                             subscribers. If each order
                                                             has a different subscriber
                                                             count `S_i`, send work is
                                                             `O(sum S_i)`; the
                                                             simplified `S_total`
                                                             denotes total sends.

  Broadcast one                 `O(S)`     `O(1)` beyond the Each subscriber is visited
  event to `S`                         subscriber collection once; emitter/network
  SSE subscribers                                            overhead is external.
  -------------------------------------------------------------------------------------

Space complexity notes: - The nearest-rider selection itself needs only
the current best candidate and distance, so its auxiliary space is
`O(1)` excluding the rider list fetched from the repository. - The
assignment retry/exclusion set can use `O(R)` space in the worst case. -
`TrackingService` intentionally retains emitter references for active
subscriptions; memory usage grows with active SSE connections and should
be managed through completion, timeout, and error cleanup.

## 6. Concurrency and state safety

-   The assignment flow uses transactional database locking to avoid
    multiple workers concurrently consuming the same order or assigning
    a rider beyond capacity.
-   The delivery flow locks the order and rider, and treats a repeated
    delivery request idempotently so the active-order count is not
    decremented twice.
-   These guarantees depend on the repository lock queries being used
    inside active transactions and on the database honoring the lock
    semantics.
-   The Kafka consumer can receive redelivered events; assignment should
    remain safe to repeat. The order's existing assignment is checked
    before a new assignment is made.
-   `READY` state persistence and Kafka publication are not atomic in
    the current design. Consider a transactional outbox for stronger
    delivery guarantees.

## 7. Tracking and ETA

The tracking endpoint returns the order status, rider name/location,
straight-line geographic distance, and an estimated number of minutes.
The current ETA calculation assumes an average speed of 20 km/h:

`estimatedMinutes = ceil(distanceKm / 20 × 60)`

This is a simple estimate, not a road-route ETA. Traffic, road geometry,
pickup delays, and live routing are not modelled.

The SSE endpoint keeps a client connection open. When a rider location
changes, the tracking service broadcasts a `tracking-update` event to
subscribers associated with the rider's orders. Clients should handle
disconnects and reconnect when appropriate.

## 8. API surface

Base path: `/api`

### Orders

-   `POST /orders`
-   `GET /orders`
-   `PUT /orders/{orderId}/preparing`
-   `PUT /orders/{orderId}/ready`
-   `PUT /orders/{orderId}/assign`
-   `PUT /orders/{orderId}/picked-up`
-   `PUT /orders/{orderId}/delivered`
-   `GET /orders/{orderId}/tracking`
-   `GET /orders/{orderId}/tracking/stream`

### Riders

-   `POST /riders`

-   `GET /riders`

-   `PUT /riders/{riderId}/location?latitude={lat}&longitude={lon}`

-   `PUT /riders/{riderId}/recalculate-active-orders`

-   `GET /health` is exposed by the health controller under
    `/api/health`.

## 9. Known limitations and possible improvements

1.  **Transactional outbox:** persist dispatch events in the same
    database transaction as the status change, then publish with a
    retrying worker.
2.  **Retry/dead-letter policy:** define retry limits and a dead-letter
    topic for messages that repeatedly fail.
3.  **Observability:** replace console logging with structured logs,
    metrics, and distributed tracing.
4.  **SSE cleanup:** verify emitter removal on completion, timeout, and
    error to avoid retaining stale connections.
5.  **Geo filtering:** for large fleets, reduce candidates with a
    spatial index/geohash before exact Haversine distance.
6.  **ETA accuracy:** use a routing provider for road distance and
    traffic-aware travel time.
7.  **Deployment configuration:** use environment-specific Kafka
    advertised listeners, managed database credentials, and secrets
    rather than local development values.
8.  **Tests:** keep unit/integration tests for lifecycle validation,
    nearest-rider selection, capacity races, duplicate delivery, Kafka
    dispatch, and SSE updates.

## 10. Verification checklist

-   [ ] `.\mvnw.cmd clean test` passes.
-   [ ] MySQL and Kafka start successfully from the Compose
    configuration.
-   [ ] Health endpoint responds.
-   [ ] An order can be created and moved through the allowed lifecycle.
-   [ ] A newly ready order is automatically assigned by the Kafka
    consumer.
-   [ ] Rider capacity is respected.
-   [ ] Tracking endpoint returns rider location, distance, and ETA.
-   [ ] SSE subscribers receive location updates.
-   [ ] Documentation reflects actual code and configuration.
-   [ ] Public repository and deployment URL are added to the README
    before submission.
