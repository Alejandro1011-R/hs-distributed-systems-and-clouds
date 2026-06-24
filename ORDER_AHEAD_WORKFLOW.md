# Order-Ahead Fulfillment Workflow

This document describes the durable workflow implemented in this branch for the
StarHarbour order-ahead assignment.

## Engine Choice

I used an own durable workflow implementation backed by PostgreSQL.

The assignment allows Cadence, Temporal, AWS Step Functions, or an own
implementation. I chose the own implementation because this project already has:

- Java HTTP server code.
- PostgreSQL setup through Docker Compose.
- Existing payment gateway/idempotency code from homework 1.
- Background worker patterns from the async payment assignment.

The workflow state is stored in `order_ahead_workflows`. The worker only keeps
temporary in-memory execution state. If the worker crashes, the database row is
still the source of truth and another worker run can continue from the last
saved status.

## State Diagram

```mermaid
stateDiagram-v2
    [*] --> PLACED
    PLACED --> VALIDATING
    VALIDATING --> RESERVING_INVENTORY
    RESERVING_INVENTORY --> WAITING_SUBSTITUTION: out of stock
    WAITING_SUBSTITUTION --> TAKING_PAYMENT: accepted
    WAITING_SUBSTITUTION --> CANCELLED: declined or timeout
    RESERVING_INVENTORY --> TAKING_PAYMENT: inventory reserved
    TAKING_PAYMENT --> TAKING_PAYMENT: retryable payment failure
    TAKING_PAYMENT --> FAILED: payment declined
    TAKING_PAYMENT --> WAITING_BARISTA_START: payment charged
    WAITING_BARISTA_START --> CANCELLED: customer cancels before making
    WAITING_BARISTA_START --> MAKING: barista-started signal
    WAITING_BARISTA_START --> WAITING_BARISTA_START: brew SLA escalation
    MAKING --> READY_FOR_PICKUP: all drinks ready
    MAKING --> MAKING: brew SLA escalation
    READY_FOR_PICKUP --> COMPLETED: customer collected
    READY_FOR_PICKUP --> ABANDONED: pickup timer expired
    CANCELLED --> [*]
    FAILED --> [*]
    COMPLETED --> [*]
    ABANDONED --> [*]
```

## Workflow Activities

The worker coordinates these activities:

| Activity | Purpose | Retry / compensation |
| --- | --- | --- |
| Validate order | Check store and coffee types. | Invalid order goes to `FAILED`. |
| Reserve inventory | Reserve store inventory for the drinks. | Released on cancellation or payment decline. |
| Take payment | Charge through the homework 1 payment API when `--url` is provided; demo scenarios can simulate failures. | Retryable failures are retried with backoff using the same idempotency key. |
| Create barista ticket | Hand the order to the barista queue. | Durable flag prevents duplicate ticket creation after restart. |
| Notify ready | Notify customer when all drinks are ready. | Durable flag prevents duplicate notification. |
| Accrue loyalty | Add loyalty after pickup. | Only runs after customer collection. |
| Refund payment | Compensation for cancellation before drinks are made. | Runs only if payment was charged. |
| Release inventory | Compensation for cancellation or payment failure. | Clears reserved inventory flag. |
| Apply waste policy | Handles orders never collected. | Runs when pickup timer expires. |
| Escalate brew SLA | Notify manager / compensation path for slow barista. | Runs once when SLA timer fires. |

## Signals And Timers

External signals:

- `barista-started`
- `drink-ready`
- `collected`
- `cancel`
- `substitution`

Timers:

- Payment retry timer.
- Substitution response deadline.
- Brew SLA deadline.
- Pickup expiry deadline.

The worker stores timer deadlines in PostgreSQL columns such as
`next_run_at`, `brew_deadline_at`, `pickup_deadline_at`, and
`substitution_deadline_at`.

## Determinism

The workflow is deterministic because decisions are based on persisted state
and explicit signals, not on hidden in-memory state.

The worker may call `Clock` to set future deadlines, but once a deadline is
stored in PostgreSQL, future decisions use the saved deadline. The payment
idempotency key is also saved as `order-ahead-{orderId}`, so a retry or restart
does not create a second logical charge.

## Compensation And Cancellation Policy

- If payment is declined, inventory is released and the order becomes `FAILED`.
- If the customer cancels before drinks are made, the workflow refunds payment
  if needed, releases inventory, and marks the order `CANCELLED`.
- If the customer tries to cancel after preparation started, the cancellation is
  rejected and the workflow keeps moving.
- If substitution is declined or times out, the order is `CANCELLED`.
- If pickup never happens, the order becomes `ABANDONED` and waste policy is
  applied.
- Loyalty is accrued only after the `collected` signal.

## Failure Scenarios

| Scenario | How it is handled |
| --- | --- |
| F1 payment activity times out repeatedly, then succeeds | `PAYMENT_TIMEOUT_THEN_SUCCESS` simulates retryable failures for the first two attempts. The third attempt succeeds with the same idempotency key. |
| F2 payment permanently declined | `PAYMENT_DECLINED` releases inventory, marks the order `FAILED`, and does not accrue loyalty. |
| F3 item out of stock | `OUT_OF_STOCK` waits for a substitution response. If no response arrives before the deadline, the order is cancelled. |
| F4 customer cancels before drinks are made | `cancel` signal before `MAKING` refunds charged payment if needed, releases inventory, and marks `CANCELLED`. |
| F5 customer never collects | Pickup timer marks the order `ABANDONED` and applies waste policy. |
| F6 worker process crashes mid-order | State is durable in PostgreSQL. On restart, worker claims rows whose lease expired and continues from saved status. |

## API

Create an order:

```bash
curl -i -X POST http://localhost:8090/api/v1/order-ahead/orders \
  -H "Content-Type: application/json" \
  -d '{
    "storeId": "store-london-01",
    "customerId": "customer-123",
    "loyaltyCardId": "card-123",
    "items": [
      {"coffeeType": "LATTE", "quantity": 2},
      {"coffeeType": "COLD_BREW", "quantity": 1}
    ],
    "scenario": "HAPPY_PATH"
  }'
```

Query status:

```bash
curl http://localhost:8090/api/v1/order-ahead/orders/{orderId}
```

Signals:

```bash
curl -X POST http://localhost:8090/api/v1/order-ahead/orders/{orderId}/signals/barista-started

curl -X POST http://localhost:8090/api/v1/order-ahead/orders/{orderId}/signals/drink-ready \
  -H "Content-Type: application/json" \
  -d '{"quantity": 3}'

curl -X POST http://localhost:8090/api/v1/order-ahead/orders/{orderId}/signals/collected

curl -X POST http://localhost:8090/api/v1/order-ahead/orders/{orderId}/signals/cancel

curl -X POST http://localhost:8090/api/v1/order-ahead/orders/{orderId}/signals/substitution \
  -H "Content-Type: application/json" \
  -d '{"accepted": true}'
```

## Demo Commands

Start PostgreSQL:

```bash
docker compose up -d --wait
```

Start the workflow server with short demo timers:

```bash
./gradlew run --args="order-ahead \
  --port 8090 \
  --database-url jdbc:postgresql://localhost:5433/coffee \
  --db-user coffee \
  --db-password coffee \
  --payment-retry-seconds 1 \
  --substitution-timeout-seconds 5 \
  --brew-sla-seconds 5 \
  --pickup-timeout-seconds 5"
```

Create demo orders:

```bash
curl -i -X POST http://localhost:8090/api/v1/order-ahead/demo/happy-path
curl -i -X POST http://localhost:8090/api/v1/order-ahead/demo/payment-timeout-then-success
curl -i -X POST http://localhost:8090/api/v1/order-ahead/demo/payment-declined
curl -i -X POST http://localhost:8090/api/v1/order-ahead/demo/out-of-stock
curl -i -X POST http://localhost:8090/api/v1/order-ahead/demo/cancel-before-made
curl -i -X POST http://localhost:8090/api/v1/order-ahead/demo/pickup-expires
curl -i -X POST http://localhost:8090/api/v1/order-ahead/demo/slow-barista
```

After creating an order, copy the `orderId` from the response and use the signal
commands above.

Suggested scenario demos:

- F1: create `payment-timeout-then-success`, wait for `paymentAttempts = 3`,
  then send barista and pickup signals.
- F2: create `payment-declined`, then query status. It should become `FAILED`.
- F3: create `out-of-stock` and do not respond for 5 seconds. It should become
  `CANCELLED`. Or send the substitution signal with `{"accepted": true}` to
  continue.
- F4: create `cancel-before-made`, wait until payment is charged and status is
  `WAITING_BARISTA_START`, then send `cancel`.
- F5: create `pickup-expires`, send `barista-started`, send `drink-ready` with
  quantity 3, then do not send `collected`. It should become `ABANDONED`.
- F6: create any non-terminal order, stop the server, restart it, then query the
  same order ID. The workflow resumes from PostgreSQL state.

Stop PostgreSQL:

```bash
docker compose down
```
