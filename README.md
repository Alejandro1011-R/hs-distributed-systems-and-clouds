# Coffee Place CSV Payment Importer

A Java command-line application that sends coffee shop payments from a CSV file
to the StarHarbour Payments API.

## Requirements

- Java 25
- [StarHarbour Payments Service](https://github.com/igor-sakhankov/harbour-cloud-26)

## CSV format

The CSV must use these headers in this order:

```csv
coffee_type,price,currency,loyalty_card_id
LATTE,3.50,EUR,card-123
ESPRESSO,2.20,EUR,card-456
```

Supported coffee types:

`ESPRESSO`, `DOUBLE_ESPRESSO`, `AMERICANO`, `LATTE`, `CAPPUCCINO`,
`FLAT_WHITE`, `MOCHA`, `CORTADO`, `MACCHIATO`, and `COLD_BREW`.

An example file is available at `examples/payments.csv`.

## Run

Start the StarHarbour Payments Service:

```bash
git clone https://github.com/igor-sakhankov/harbour-cloud-26.git
cd harbour-cloud-26
./gradlew bootRun
```

In another terminal, run the importer:

```bash
./gradlew run --args="\
  --file examples/payments.csv \
  --store-id store-barcelona-01 \
  --url http://localhost:8080"
```

## Reliability

The importer validates the CSV, retries temporary failures, and uses stable
idempotency keys to prevent duplicate payments.

## Tests

```bash
./gradlew test
```

## HTTP service mode

The importer can run as an asynchronous HTTP service. It stores the entire CSV
in PostgreSQL before responding, then a background worker delivers each payment
to the Central System.

Start the two PostgreSQL shards:

```bash
docker compose up -d --wait
```

Start the importer:

```bash
./gradlew run --args="server \
  --port 8081 \
  --url http://localhost:8080 \
  --shard jdbc:postgresql://localhost:5433/coffee \
  --shard jdbc:postgresql://localhost:5434/coffee \
  --db-user coffee \
  --db-password coffee"
```

Submit a CSV file as the request body:

```bash
curl -i -X POST http://localhost:8081/api/v1/imports \
  -H "Store-Id: store-barcelona-01" \
  -H "X-File-Name: payments.csv" \
  -H "Content-Type: text/csv" \
  --data-binary @examples/payments.csv
```

The service responds immediately with `202 Accepted`:

```json
{
  "requestId": "acca6733-2744-423a-a719-8980af055b35",
  "status": "PENDING",
  "statusUrl": "/api/v1/imports/acca6733-2744-423a-a719-8980af055b35"
}
```

Query the request status:

```bash
curl http://localhost:8081/api/v1/imports/acca6733-2744-423a-a719-8980af055b35
```

Status progresses through `PENDING`, `PROCESSING`, and `DONE`. A permanent
payment failure changes the request to `FAILED`.

The service exposes `GET /health` for load-balancer health checks.

### Database sharding

`import_requests` and `payments` exist on every PostgreSQL shard. A request and
all its payments are stored together on exactly one shard:

```text
shard = floorMod(requestId.hashCode(), configuredShardCount)
```

The `requestId` therefore routes both writes and status reads without querying
every database. The number of shards is the number of configured `--shard`
URLs, and at least two are required.

The shard list is static. Changing its size remaps request IDs under hash-mod-N,
so resharding is intentionally not supported by this homework. Every
application instance must use the same shard URLs in the same order.

Workers use PostgreSQL row locks with `FOR UPDATE SKIP LOCKED`. Multiple
application instances can share the same shards without claiming the same
request concurrently.

Run PostgreSQL integration tests with:

```bash
RUN_POSTGRES_TESTS=true ./gradlew test
```

Stop the databases with:

```bash
docker compose down
```

## HTTP 302 redirect load balancer

The project also contains a redirect load balancer for multiple instances of
the payment importer HTTP service.

Start two importer instances:

```bash
./gradlew run --args="server \
  --port 8081 \
  --url http://localhost:9090 \
  --shards jdbc:postgresql://localhost:5433/coffee,jdbc:postgresql://localhost:5434/coffee"

./gradlew run --args="server \
  --port 8082 \
  --url http://localhost:9090 \
  --shards jdbc:postgresql://localhost:5433/coffee,jdbc:postgresql://localhost:5434/coffee"
```

Here `9090` is the Central System and `8081`/`8082` are two instances of this
project. Start the load balancer on port `8080`:

```bash
./gradlew runLoadBalancer --args="\
  --port 8080 \
  --backend http://localhost:8081 \
  --backend http://localhost:8082"
```

Every application request receives `302 Found` with a `Location` header that
points to one healthy backend. The original path and query string are
preserved.

```bash
curl -i -X POST http://localhost:8080/api/v1/imports \
  -H "Store-Id: store-barcelona-01" \
  -H "Content-Type: text/csv" \
  --data-binary @examples/payments.csv
```

### Design decisions

- **Service list:** instances are supplied explicitly with `--backend`. This is
  simple for local processes and works with stable container or VM DNS names.
  In a platform deployment, the same list can be generated from the platform's
  service registry and passed to this process.
- **Health check:** the balancer sends `GET /health` to every importer instance
  at startup and every five seconds. Only `2xx` responses are healthy.
  Connection errors, timeouts, and other statuses remove the instance from
  rotation. Use `--health-path` to override the endpoint.
- **Algorithm:** round-robin distributes requests evenly across the current
  healthy set. When no backend is healthy, the balancer returns
  `503 Service Unavailable`.

Balancer status endpoints:

- `GET /lb/health` returns `200` when at least one backend is healthy, otherwise
  `503`.
- `GET /lb/backends` lists all configured backends and their current status.

The interval and timeout can be configured with
`--health-interval-seconds` and `--health-timeout-seconds`.

## Order-ahead workflow

The project also contains a durable order-ahead fulfillment workflow. It
orchestrates payment, inventory reservation, barista signals, pickup timers,
cancellation, compensation, and loyalty accrual.

Run it with:

```bash
docker compose up -d --wait

./gradlew run --args="order-ahead \
  --port 8090 \
  --database-url jdbc:postgresql://localhost:5433/coffee \
  --db-user coffee \
  --db-password coffee"
```

The detailed workflow report, state diagram, and demo commands are in
`ORDER_AHEAD_WORKFLOW.md`.
