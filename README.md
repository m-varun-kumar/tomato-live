# Tomato Live: Order Dispatch and Live Tracking Backend

- Repository: https://github.com/m-varun-kumar/tomato-live
- Live URL: https://tomato-live-5ms3.onrender.com
- API docs: `/docs`

Stack: Java 21, Spring Boot 4.0.11, Spring Data JPA, MySQL, Apache Kafka (Aiven), Render.

## Order flow

1. `POST /api/orders` creates a `PLACED` order with payment `PENDING`.
2. A signed payment webhook marks it `PAID`.
3. The order moves to `PREPARING`, then `READY`.
4. `READY` publishes the order id to the Kafka topic `order-ready`.
5. The consumer creates a 60-second offer for the nearest available rider.
6. The rider accepts, and the order becomes `ASSIGNED`.
7. The order moves to `PICKED_UP`, then `DELIVERED`.

## API

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/orders` | Create order (header `Idempotency-Key`) |
| GET | `/api/orders`, `/api/orders/{id}` | Read orders |
| POST | `/api/payments/webhook` | Payment webhook (header `X-Signature`) |
| PUT | `/api/orders/{id}/preparing`, `/ready`, `/picked-up`, `/delivered` | Change status |
| POST | `/api/orders/{id}/status` | Change status with `{"status":"READY"}` |
| PUT | `/api/orders/{id}/assign` | Manual assignment (paid, `READY` order) |
| GET | `/api/orders/{id}/tracking`, `/track` | Rider position, distance, ETA |
| GET | `/api/orders/{id}/tracking/stream` | Updates over SSE |
| POST, GET | `/api/riders` | Create and list riders |
| PUT, POST | `/api/riders/{id}/location` | Update location |
| GET | `/api/riders/{id}/offers` | Pending offers |
| POST | `/api/riders/{id}/offers/{offerId}/accept` | Accept offer |
| PUT | `/api/riders/{id}/recalculate-active-orders` | Repair capacity count |
| POST | `/api/eval/actors` | Create evaluation actors |

Order body:

```json
{"customerName": "Asha", "latitude": 12.9716, "longitude": 77.5946, "total": 250}
```

Rider body:

```json
{"name": "Ravi", "latitude": 12.97, "longitude": 77.59, "capacity": 2}
```

Webhook body:

```json
{"id": "evt_1", "type": "payment.succeeded", "data": {"order_id": 1, "amount": 250}}
```

`X-Signature` is `t=<unix seconds>,v1=<hex HMAC-SHA256 of "t.rawBody">`. Timestamps more than 300 seconds from server time are rejected. Repeated event ids return `already_processed`.

## Configuration

Set these as environment variables; do not commit values: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `KAFKA_BOOTSTRAP_SERVERS`, `KAFKA_USERNAME`, `KAFKA_PASSWORD`, `KAFKA_SASL_MECHANISM`, `KAFKA_SECURITY_PROTOCOL`, `PAYMENT_WEBHOOK_SECRET`.

For Aiven, also set `SPRING_KAFKA_PROPERTIES_SSL_TRUSTSTORE_TYPE=PEM` and `SPRING_KAFKA_PROPERTIES_SSL_TRUSTSTORE_LOCATION` to the path of the Aiven CA certificate. Create the `order-ready` topic.

## Verified on the live deployment (26 December 2026)

Order creation, repeated idempotency key, signed payment, duplicate webhook, `PREPARING`, `READY`, Kafka dispatch, offer, accept, tracking, pickup and delivery.

Not verified live: SSE, `/docs`, evaluation endpoint, invalid signatures, offer expiry, concurrent load.

## Concurrency

- Offer acceptance and manual assignment lock the order and rider rows, and capacity is rechecked under the lock.
- A redelivered Kafka event reuses an unexpired pending offer.
- Delivering a delivered order again does not release capacity twice.

## Complexity

`A` = available riders, `E` = expired offers, `H` = offers for one order, `N` = orders ever assigned to one rider.

| Operation | Time | Extra memory |
|---|---|---|
| Nearest rider | O(A) | O(A) to load riders; O(1) to track the best |
| Create offer | O(H + A) | O(H + A) |
| Get offers with retries (worst case) | O(E x (H + A)), plus the rider's pending offers | O(E + H + A) |
| Location update | O(N) | O(N) |
| Distance and ETA | O(1) | O(1) |

These estimates exclude database, lock and network costs.

50,000 orders per day averages about 0.6 orders per second. Peak traffic will be higher. The system has not been load tested.

## Known limitations and next steps

- Offers are retried only when a rider requests offers. A scheduler is needed.
- Kafka publishing is not atomic with the database update. A transactional outbox is needed.
- Failed consumer events have no dead-letter topic.
- Concurrent creates with the same idempotency key, or concurrent webhooks for one order, need stronger handling.
- `PREPARING` and `READY` changes do not lock the order.
- There is no authentication; evaluation tokens are not enforced, and evaluation restaurants and customers are not stored.
- Nearest rider uses straight-line distance and scans all available riders. A spatial index would scale better.
- Free hosting and Kafka tiers can sleep or power off when inactive.

## Run locally

```powershell
docker compose up -d mysql kafka
$env:DB_PASSWORD = "<your local password>"
.\mvnw.cmd spring-boot:run
```

The local port is 8081.
