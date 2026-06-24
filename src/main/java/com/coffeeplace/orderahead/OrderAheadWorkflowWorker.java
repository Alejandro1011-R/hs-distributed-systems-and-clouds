package com.coffeeplace.orderahead;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class OrderAheadWorkflowWorker implements AutoCloseable {
    private final OrderAheadRepository repository;
    private final OrderAheadActivities activities;
    private final Duration pollInterval;
    private final Duration lease;
    private final Duration paymentRetryDelay;
    private final Duration substitutionTimeout;
    private final Duration brewSla;
    private final Duration pickupTimeout;
    private final Clock clock;
    private final String workerId;
    private final ScheduledExecutorService scheduler;

    public OrderAheadWorkflowWorker(
            OrderAheadRepository repository,
            OrderAheadActivities activities,
            Duration pollInterval,
            Duration lease,
            Duration paymentRetryDelay,
            Duration substitutionTimeout,
            Duration brewSla,
            Duration pickupTimeout,
            Clock clock
    ) {
        this.repository = repository;
        this.activities = activities;
        this.pollInterval = pollInterval;
        this.lease = lease;
        this.paymentRetryDelay = paymentRetryDelay;
        this.substitutionTimeout = substitutionTimeout;
        this.brewSla = brewSla;
        this.pickupTimeout = pickupTimeout;
        this.clock = clock;
        this.workerId = UUID.randomUUID().toString();
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "order-ahead-workflow-worker");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void start() {
        scheduler.scheduleWithFixedDelay(
                this::runSafely,
                0,
                pollInterval.toMillis(),
                TimeUnit.MILLISECONDS
        );
    }

    public boolean runOnce() throws Exception {
        Optional<WorkflowClaim> claim = repository.claimNext(workerId, lease);
        if (claim.isEmpty()) {
            return false;
        }
        Optional<OrderAheadWorkflowState> state = repository.findState(claim.get().orderId());
        if (state.isEmpty()) {
            return true;
        }
        try {
            process(state.get());
            repository.save(state.get());
        } catch (Exception e) {
            OrderAheadWorkflowState failed = state.get();
            failed.status(OrderAheadStatus.FAILED);
            failed.error(e.getMessage());
            failed.nextRunAt(null);
            repository.save(failed);
            repository.addEvent(failed.orderId(), "WORKFLOW_FAILED", e.getMessage());
        }
        return true;
    }

    private void process(OrderAheadWorkflowState state) throws Exception {
        Instant now = clock.instant();
        if (state.cancelRequested() && canCancelWithRefund(state.status())) {
            cancelBeforeMade(state);
            return;
        }
        if (state.cancelRequested() && !canCancelWithRefund(state.status())) {
            state.cancelRequested(false);
            state.error("Cancellation rejected because preparation already started.");
            repository.addEvent(state.orderId(), "CANCEL_REJECTED", state.error());
        }

        switch (state.status()) {
            case PLACED -> {
                state.status(OrderAheadStatus.VALIDATING);
                state.nextRunAt(now);
                repository.addEvent(state.orderId(), "VALIDATION_STARTED", "Workflow started validating the order.");
            }
            case VALIDATING -> {
                activities.validate(state);
                state.status(OrderAheadStatus.RESERVING_INVENTORY);
                state.nextRunAt(now);
                repository.addEvent(state.orderId(), "ORDER_VALIDATED", "Order items and store were validated.");
            }
            case RESERVING_INVENTORY -> reserveInventory(state, now);
            case WAITING_SUBSTITUTION -> waitForSubstitution(state, now);
            case TAKING_PAYMENT -> takePayment(state, now);
            case WAITING_BARISTA_START -> waitForBaristaStart(state, now);
            case MAKING -> waitForDrinks(state, now);
            case READY_FOR_PICKUP -> waitForPickup(state, now);
            case COMPLETED, CANCELLED, FAILED, ABANDONED -> state.nextRunAt(null);
        }
    }

    private void reserveInventory(OrderAheadWorkflowState state, Instant now) throws Exception {
        if (!activities.reserveInventory(state)) {
            state.status(OrderAheadStatus.WAITING_SUBSTITUTION);
            state.substitutionDeadlineAt(now.plus(substitutionTimeout));
            state.nextRunAt(state.substitutionDeadlineAt());
            repository.addEvent(
                    state.orderId(),
                    "SUBSTITUTION_OFFERED",
                    "An item is out of stock; the workflow is waiting for customer response."
            );
            return;
        }
        state.status(OrderAheadStatus.TAKING_PAYMENT);
        state.nextRunAt(now);
        repository.addEvent(state.orderId(), "INVENTORY_RESERVED", "Store inventory was reserved.");
    }

    private void waitForSubstitution(OrderAheadWorkflowState state, Instant now) throws Exception {
        if (Boolean.TRUE.equals(state.substitutionAccepted())) {
            activities.reserveInventory(state);
            state.status(OrderAheadStatus.TAKING_PAYMENT);
            state.nextRunAt(now);
            repository.addEvent(state.orderId(), "SUBSTITUTION_ACCEPTED", "Substitution accepted; continuing to payment.");
            return;
        }
        if (Boolean.FALSE.equals(state.substitutionAccepted())
                || !now.isBefore(state.substitutionDeadlineAt())) {
            state.status(OrderAheadStatus.CANCELLED);
            state.nextRunAt(null);
            state.error("Substitution declined or timed out.");
            repository.addEvent(state.orderId(), "ORDER_CANCELLED", state.error());
            return;
        }
        state.nextRunAt(state.substitutionDeadlineAt());
    }

    private void takePayment(OrderAheadWorkflowState state, Instant now) throws Exception {
        state.paymentAttempts(state.paymentAttempts() + 1);
        PaymentActivityResult result = activities.takePayment(state);
        switch (result.kind()) {
            case SUCCESS -> {
                state.paymentCharged(true);
                state.remotePaymentId(result.remotePaymentId());
                activities.createBaristaTicket(state);
                state.status(OrderAheadStatus.WAITING_BARISTA_START);
                state.brewDeadlineAt(now.plus(brewSla));
                state.nextRunAt(state.brewDeadlineAt());
                state.error(null);
                repository.addEvent(
                        state.orderId(),
                        "PAYMENT_TAKEN",
                        "Payment succeeded with idempotency key " + state.idempotencyKey() + "."
                );
                repository.addEvent(state.orderId(), "BARISTA_TICKET_CREATED", "Ticket was sent to the barista queue.");
            }
            case RETRYABLE_FAILURE -> {
                state.error(result.message());
                state.nextRunAt(now.plus(paymentRetryDelay.multipliedBy(state.paymentAttempts())));
                repository.addEvent(state.orderId(), "PAYMENT_RETRY", result.message());
            }
            case PERMANENT_FAILURE -> {
                activities.releaseInventory(state);
                state.status(OrderAheadStatus.FAILED);
                state.nextRunAt(null);
                state.error(result.message());
                repository.addEvent(state.orderId(), "PAYMENT_DECLINED", result.message());
            }
        }
    }

    private void waitForBaristaStart(OrderAheadWorkflowState state, Instant now) throws Exception {
        if (state.baristaStarted()) {
            state.status(OrderAheadStatus.MAKING);
            state.nextRunAt(state.brewDeadlineAt());
            repository.addEvent(state.orderId(), "DRINKS_STARTED", "Barista started preparing the drinks.");
            return;
        }
        if (!state.escalated() && !now.isBefore(state.brewDeadlineAt())) {
            activities.notifyManager(state);
            state.nextRunAt(null);
            repository.addEvent(state.orderId(), "BREW_SLA_ESCALATED", "Barista did not start before the SLA deadline.");
            return;
        }
        state.nextRunAt(state.brewDeadlineAt());
    }

    private void waitForDrinks(OrderAheadWorkflowState state, Instant now) throws Exception {
        if (state.readyDrinks() >= state.totalDrinks()) {
            activities.notifyReady(state);
            state.status(OrderAheadStatus.READY_FOR_PICKUP);
            state.pickupDeadlineAt(now.plus(pickupTimeout));
            state.nextRunAt(state.pickupDeadlineAt());
            repository.addEvent(state.orderId(), "READY_FOR_PICKUP", "Customer was notified that the order is ready.");
            return;
        }
        if (!state.escalated() && !now.isBefore(state.brewDeadlineAt())) {
            activities.notifyManager(state);
            state.nextRunAt(null);
            repository.addEvent(state.orderId(), "BREW_SLA_ESCALATED", "Drinks were not ready before the SLA deadline.");
            return;
        }
        state.nextRunAt(state.brewDeadlineAt());
    }

    private void waitForPickup(OrderAheadWorkflowState state, Instant now) throws Exception {
        if (state.collected()) {
            activities.accrueLoyalty(state);
            state.status(OrderAheadStatus.COMPLETED);
            state.nextRunAt(null);
            repository.addEvent(state.orderId(), "ORDER_COMPLETED", "Customer collected the order; loyalty points accrued.");
            return;
        }
        if (!now.isBefore(state.pickupDeadlineAt())) {
            activities.applyWastePolicy(state);
            state.status(OrderAheadStatus.ABANDONED);
            state.nextRunAt(null);
            state.error("Pickup deadline expired.");
            repository.addEvent(state.orderId(), "ORDER_ABANDONED", "Pickup timer expired; waste policy applied.");
            return;
        }
        state.nextRunAt(state.pickupDeadlineAt());
    }

    private void cancelBeforeMade(OrderAheadWorkflowState state) throws Exception {
        activities.refundPayment(state);
        activities.releaseInventory(state);
        state.status(OrderAheadStatus.CANCELLED);
        state.nextRunAt(null);
        state.error("Customer cancelled before drinks were made.");
        repository.addEvent(state.orderId(), "ORDER_CANCELLED", state.error());
    }

    private static boolean canCancelWithRefund(OrderAheadStatus status) {
        return switch (status) {
            case PLACED, VALIDATING, RESERVING_INVENTORY, WAITING_SUBSTITUTION,
                 TAKING_PAYMENT, WAITING_BARISTA_START -> true;
            default -> false;
        };
    }

    private void runSafely() {
        try {
            while (runOnce()) {
                // Drain all currently runnable workflows before sleeping.
            }
        } catch (Exception e) {
            System.err.println("Order-ahead worker failed: " + e.getMessage());
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
