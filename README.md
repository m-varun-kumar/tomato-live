# Tomato Live: Order Dispatch and Live Tracking Backend

- Live: https://tomato-live-5ms3.onrender.com
- API docs: https://tomato-live-5ms3.onrender.com/docs
- Design: [ARCHITECTURE.md](ARCHITECTURE.md)

Java 21, Spring Boot 4, MySQL, Kafka (Aiven), deployed on Render.

## Setup

1. Copy the names in `.env.example` into your environment (Spring does not load the file by itself).
2. `docker compose up -d`
3. `./mvnw spring-boot:run` (port 8081)

For Aiven also set `SPRING_KAFKA_PROPERTIES_SSL_TRUSTSTORE_TYPE=PEM` and `SPRING_KAFKA_PROPERTIES_SSL_TRUSTSTORE_LOCATION` to the CA certificate path, and create the `order-ready` topic.

## Authentication

Send `Authorization: Bearer <token>`. It is enforced when `AUTH_ENABLED=true`.

- `POST /api/auth/register` with `{"username", "password", "role"}`; role is `CUSTOMER`, `RESTAURANT` or `RIDER` (riders also send `latitude`, `longitude`).
- `POST /api/auth/login` with `{"username", "password"}`. The admin username is `admin`, with the `ADMIN_PASSWORD` value.
- `POST /api/eval/actors` (when `EVAL_ENABLED=true`) returns ready-made JWT tokens, valid for 24 hours.

Restaurants are not linked to particular orders.

## API

| Endpoint | Purpose |
|---|---|
| `POST /api/orders` | Create (`Idempotency-Key` header), body `customerName, latitude, longitude, total` |
| `GET /api/orders/{id}` | Read order |
| `POST /api/orders/{id}/status` | `ACCEPTED`, `READY`, `PICKED_UP`, `DELIVERED`, `CANCELLED` |
| `POST /api/payments/webhook` | Signed payment event (`X-Signature`) |
| `POST /api/riders/{id}/location` | Rider ping |
| `GET /api/riders/{id}/offers` | Pending offers |
| `POST /api/riders/{id}/offers/{offerId}/accept` | Accept offer |
| `GET /api/orders/{id}/track` | SSE stream (`tracking-update` events) |
| `POST /api/support/ask` | Body `{"order_id": 1, "question": "Where is my order?"}` |

Flow: `PLACED` → payment → `ACCEPTED` → `READY` → offer → rider accepts → `PICKED_UP` → `DELIVERED`.

## Feature status (26 December 2026)

| Area | Status |
|---|---|
| Order states, idempotent creation | Main path verified live; cancellation not tested |
| Signed, replay-safe payment webhook | Valid and duplicate events verified live; forged events not tested |
| Kafka dispatch, offers, acceptance | Verified live |
| 30 s offer expiry, 10 km radius, double-assignment locks | Implemented, not tested under load |
| SSE tracking and ETA | Snapshot verified live |
| Test actors, `/docs` | Verified live |
| AI support with tool calls, delay reason | Verified live |
| JWT auth and roles | Implemented; token signing unit tested |
| Redis/PostGIS location store | Not implemented |
| 60 s offline detection | Implemented, unit tested |
| Unit tests for dispatch and order rules | Implemented |
| Load simulator and rate limiting bonus | Implemented, verified live |
| Race integration tests | Not implemented |

## Availability

Free hosting sleeps when idle and free Kafka can power off. Aiven has announced that free Kafka services end on 16 January 2027.

## AI usage log

| Tool | Used for |
|---|---|
| Claude (Anthropic) | Diagnosing the Kafka DNS and certificate failures; writing the changes for order states, SSE, offer expiry, locking and the support endpoint; test script; documentation |
| Groq `openai/gpt-oss-120b` | Runtime model for `/api/support/ask` |

## Simulator and bonus

- Load simulator: `java simulator/Simulator.java 200 100`
- Rate limiting: login, registration and AI support allow 10 requests per minute per client and path, then return 429.
