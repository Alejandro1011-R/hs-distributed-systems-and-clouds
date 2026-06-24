package com.coffeeplace.orderahead;

import com.coffeeplace.importer.delivery.DeliveryResult;
import com.coffeeplace.importer.delivery.PaymentGateway;
import com.coffeeplace.importer.model.DeliveryStatus;
import com.coffeeplace.importer.model.LedgerPayment;

import java.util.Optional;

public final class OrderAheadActivities {
    private final Optional<PaymentGateway> paymentGateway;

    public OrderAheadActivities(Optional<PaymentGateway> paymentGateway) {
        this.paymentGateway = paymentGateway;
    }

    public void validate(OrderAheadWorkflowState state) {
        if (state.storeId() == null || state.storeId().isBlank()) {
            throw new IllegalArgumentException("Store is required");
        }
        if (state.storeId().contains("closed")) {
            throw new IllegalArgumentException("Store is closed");
        }
        if (state.items() == null || state.items().isEmpty()) {
            throw new IllegalArgumentException("At least one item is required");
        }
        for (OrderAheadItem item : state.items()) {
            if (item.quantity() < 1) {
                throw new IllegalArgumentException("Item quantity must be positive");
            }
            if (!OrderAheadPricing.knownCoffeeType(item.coffeeType())) {
                throw new IllegalArgumentException("Unknown coffee type: " + item.coffeeType());
            }
        }
    }

    public boolean reserveInventory(OrderAheadWorkflowState state) {
        if (state.scenario() == DemoScenario.OUT_OF_STOCK && state.substitutionAccepted() == null) {
            return false;
        }
        state.inventoryReserved(true);
        return true;
    }

    public PaymentActivityResult takePayment(OrderAheadWorkflowState state) {
        if (state.scenario() == DemoScenario.PAYMENT_DECLINED) {
            return PaymentActivityResult.permanentFailure("Saved card was declined");
        }
        if (state.scenario() == DemoScenario.PAYMENT_TIMEOUT_THEN_SUCCESS
                && state.paymentAttempts() < 3) {
            return PaymentActivityResult.retryableFailure("Simulated payment timeout");
        }
        if (paymentGateway.isPresent()
                && state.scenario() != DemoScenario.PAYMENT_TIMEOUT_THEN_SUCCESS) {
            LedgerPayment payment = new LedgerPayment(
                    0,
                    state.orderId().toString(),
                    1,
                    state.storeId(),
                    state.idempotencyKey(),
                    state.items().getFirst().coffeeType(),
                    state.totalAmount(),
                    "EUR",
                    state.loyaltyCardId(),
                    DeliveryStatus.PENDING
            );
            DeliveryResult result = paymentGateway.get().send(payment);
            return switch (result.kind()) {
                case CREATED, ALREADY_PROCESSED -> PaymentActivityResult.success(result.remotePaymentId());
                case RETRYABLE_FAILURE -> PaymentActivityResult.retryableFailure(result.message());
                case PERMANENT_FAILURE -> PaymentActivityResult.permanentFailure(result.message());
            };
        }
        return PaymentActivityResult.success("demo-payment-" + state.orderId());
    }

    public void createBaristaTicket(OrderAheadWorkflowState state) {
        state.baristaTicketCreated(true);
    }

    public void notifyReady(OrderAheadWorkflowState state) {
        state.readyNotified(true);
    }

    public void notifyManager(OrderAheadWorkflowState state) {
        state.escalated(true);
    }

    public void releaseInventory(OrderAheadWorkflowState state) {
        state.inventoryReserved(false);
    }

    public void refundPayment(OrderAheadWorkflowState state) {
        if (state.paymentCharged()) {
            state.refundIssued(true);
        }
    }

    public void accrueLoyalty(OrderAheadWorkflowState state) {
        state.loyaltyAccrued(true);
    }

    public void applyWastePolicy(OrderAheadWorkflowState state) {
        state.wasteApplied(true);
    }
}
