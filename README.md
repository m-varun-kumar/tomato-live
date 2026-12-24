# Tomato Live --- Order Dispatch and Live Tracking Backend

Tomato Live is a Spring Boot backend for managing food-delivery orders,
assigning available riders, and exposing order/rider tracking
information. Kafka is used to trigger asynchronous dispatch when an
order becomes ready, and Server-Sent Events (SSE) can stream tracking
updates to connected clients.

## Technology stack

-   Java 21
-   Spring Boot
-   Spring Data JPA / Hibernate
-   MySQL
-   Apache Kafka
-   Server-Sent Events (SSE)
-   Maven Wrapper
-   Docker Compose for local infrastructure

## Main capabilities

-   Create and list orders.
-   Move orders through the supported lifecycle: `PLACED`, `PREPARING`,
    `READY`, `ASSIGNED`, `PICKED_UP`, `DELIVERED`, and `CANCELLED` (only
    transitions implemented by the application are available through its
    endpoints).
-   Register and list riders.
-   Find a nearby available rider with remaining capacity.
-   Trigger automatic rider assignment through the `order-ready` Kafka
    topic.
-   Update rider coordinates and publish tracking updates to connected
    SSE clients.
-   Calculate distance and estimated travel time for an order with an
    assigned rider.
-   Recalculate a rider's active-order count.

## Architecture overview

1.  The REST controllers accept HTTP requests and delegate business
    operations to services.
2.  Services validate lifecycle rules and persist entities through
    Spring Data repositories.
3.  When an order is marked ready, `DispatchEventProducer` publishes the
    order ID to Kafka topic `order-ready`.
4.  `DispatchWorker` consumes the event and calls the order assignment
    service.
5.  Rider selection compares the order's coordinates with eligible
    riders and selects the nearest candidate. Assignment rechecks
    availability/capacity while using database locks to reduce
    concurrent double-assignment risk.
6.  `TrackingService` maintains SSE emitters and sends tracking updates
    when rider locations change.

See [ARCHITECTURE.md](ARCHITECTURE.md) for sequence details, concurrency
notes, and complexity analysis.

## Requirements

-   JDK 21
-   Docker Desktop with Docker Compose
-   Git
-   Windows PowerShell commands below assume the project root is the
    directory containing `pom.xml` and
    `compose.yaml`/`docker-compose.yml`.

## Local setup

### 1. Start infrastructure

From the project root, start the services defined in the Compose file:

``` powershell
docker compose up -d mysql kafka
docker compose ps
```

The current local setup uses MySQL host port `3307` and Kafka host port
`9092`. If your Compose file uses different port mappings, use those
values in the application configuration.

### 2. Configure the database password

The application uses the environment variable `DB_PASSWORD`. In
PowerShell:

``` powershell
$env:DB_PASSWORD = "local_dev_password"
```

Use the value configured for your local MySQL container. Do not commit
production credentials or real secrets.

### 3. Run tests

``` powershell
.\mvnw.cmd clean test
```

### 4. Run the application

In the same PowerShell session where `DB_PASSWORD` is set:

``` powershell
.\mvnw.cmd spring-boot:run
```

Alternatively, run `TomatoLiveApplication` from the IDE with
`DB_PASSWORD` configured in the run configuration.

The application has been configured locally to use port `8081`.

### 5. Check application health

``` http
GET http://localhost:8081/api/health
```

## API reference

Base URL for local development: `http://localhost:8081`

The following endpoint list reflects the implemented controller routes;
request DTO validation and lifecycle rules still apply.

### Orders

  -----------------------------------------------------------------------------------------
  Method                  Path                                      Purpose
  ----------------------- ----------------------------------------- -----------------------
  `POST`                  `/api/orders`                             Create an order

  `GET`                   `/api/orders`                             List orders

  `PUT`                   `/api/orders/{orderId}/preparing`         Move a placed order to
                                                                    preparing

  `PUT`                   `/api/orders/{orderId}/ready`             Mark a preparing order
                                                                    ready and publish a
                                                                    Kafka dispatch event

  `PUT`                   `/api/orders/{orderId}/assign`            Manually trigger rider
                                                                    assignment

  `PUT`                   `/api/orders/{orderId}/picked-up`         Mark an assigned order
                                                                    picked up

  `PUT`                   `/api/orders/{orderId}/delivered`         Mark an
                                                                    assigned/picked-up
                                                                    order delivered and
                                                                    release rider capacity

  `GET`                   `/api/orders/{orderId}/tracking`          Return rider location,
                                                                    distance, and estimated
                                                                    minutes

  `GET`                   `/api/orders/{orderId}/tracking/stream`   Subscribe to tracking
                                                                    updates over SSE
  -----------------------------------------------------------------------------------------

### Riders

  -----------------------------------------------------------------------------------------------------------------
  Method                  Path                                                              Purpose
  ----------------------- ----------------------------------------------------------------- -----------------------
  `POST`                  `/api/riders`                                                     Create a rider

  `GET`                   `/api/riders`                                                     List riders

  `PUT`                   `/api/riders/{riderId}/location?latitude={lat}&longitude={lon}`   Update rider
                                                                                            coordinates and notify
                                                                                            tracking subscribers

  `PUT`                   `/api/riders/{riderId}/recalculate-active-orders`                 Recalculate active
                                                                                            orders for a rider
  -----------------------------------------------------------------------------------------------------------------

### Example order payload

``` json
{
  "customerName": "Example Customer",
  "latitude": 12.9716,
  "longitude": 77.5946
}
```

### Example rider payload

Check the current rider request DTO in the source before using this
example, because its exact field names are defined by that DTO. Common
fields in this project include rider name, latitude, longitude, and
capacity.

## Automatic dispatch test

1.  Start MySQL and Kafka.
2.  Create an order with `POST /api/orders`.
3.  Move the new order to `PREPARING` with
    `PUT /api/orders/{id}/preparing`.
4.  Mark it `READY` with `PUT /api/orders/{id}/ready`.
5.  Wait briefly for the asynchronous Kafka consumer.
6.  Call `GET /api/orders` and verify the order becomes `ASSIGNED` and
    has a rider.

Kafka must be reachable at the configured bootstrap address. If dispatch
does not happen, check `docker ps`,
`docker logs --tail 100 tomato-kafka`, and the Spring Boot console.

## Validation and operational notes

-   Order and rider coordinates should be valid latitude/longitude
    values.
-   Rider capacity and active-order counts determine eligibility.
-   Order state transitions are enforced by the service layer.
-   Delivery is designed to avoid decrementing rider active-order count
    more than once for an already-delivered order.
-   SSE connections are long-lived; clients should reconnect if the
    connection closes.
-   The local Compose credentials are development-only examples. Replace
    them with managed secrets in any deployed environment.
-   Localhost-based Kafka listener configuration is for a locally
    running application. A deployed application needs a Kafka
    listener/address reachable from the deployment environment.

## Testing

Run:

``` powershell
.\mvnw.cmd clean test
```

The project was reported to pass this command during local development.
Re-run it after any code or configuration changes.

## Complexity

The key algorithmic complexity assumptions are documented in
[ARCHITECTURE.md](ARCHITECTURE.md). The nearest-rider selection examines
eligible riders linearly, so the selection step is `O(R)` time and
`O(1)` auxiliary space when tracking only the current best candidate.
Database query/locking costs are not included in that algorithmic
estimate.

## Repository checklist

Before submission:

-   [ ] Commit source code and these documentation files.
-   [ ] Ensure the repository is public if the assignment requires
    public access.
-   [ ] Remove secrets and local-only credentials from committed
    configuration.
-   [ ] Verify the README commands from a clean checkout.
-   [ ] Add the actual repository URL and deployed URL after deployment.
-   [ ] Prepare a walkthrough demonstrating order creation, status
    transitions, Kafka dispatch, rider selection, tracking/SSE, and
    complexity trade-offs.
