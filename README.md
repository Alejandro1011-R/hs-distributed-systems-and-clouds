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

The importer can also run as an HTTP service so multiple instances can receive
import jobs:

```bash
./gradlew run --args="server \
  --port 8081 \
  --url http://localhost:8080"
```

Submit a CSV file as the request body:

```bash
curl -i -X POST http://localhost:8081/api/v1/imports \
  -H "Store-Id: store-barcelona-01" \
  -H "X-File-Name: payments.csv" \
  -H "Content-Type: text/csv" \
  --data-binary @examples/payments.csv
```

The response contains the import hash and delivery summary. Invalid CSV files
return `422 Unprocessable Entity`; temporary or permanent delivery failures
return `502 Bad Gateway`.

The service exposes `GET /health` for load-balancer health checks. By default,
each instance stores its ledger in `.payment-importer-<port>.db`. The
idempotency key for every row is derived from the store, CSV hash, and row
number, so retrying the same import through a different instance does not
create duplicate payments in the Central System.

Run another instance by selecting a different port:

```bash
./gradlew run --args="server \
  --port 8082 \
  --url http://localhost:8080"
```
