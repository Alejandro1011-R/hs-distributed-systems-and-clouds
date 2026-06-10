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
