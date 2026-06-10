package com.coffeeplace.importer.delivery;

import com.coffeeplace.importer.ledger.PaymentLedger;
import com.coffeeplace.importer.model.DeliveryStatus;
import com.coffeeplace.importer.model.DeliverySummary;
import com.coffeeplace.importer.model.LedgerPayment;

import java.sql.SQLException;
import java.util.List;

public final class PaymentDeliveryService {
    private final PaymentLedger ledger;
    private final PaymentGateway gateway;
    private final RetryPolicy retryPolicy;

    public PaymentDeliveryService(
            PaymentLedger ledger,
            PaymentGateway gateway,
            RetryPolicy retryPolicy
    ) {
        this.ledger = ledger;
        this.gateway = gateway;
        this.retryPolicy = retryPolicy;
    }

    public DeliverySummary deliverPending(String importHash, String storeId) throws SQLException {
        int previouslySent = ledger.countByStatus(importHash, storeId, DeliveryStatus.SENT);
        List<LedgerPayment> pending = ledger.findPending(importHash, storeId);
        int created = 0;
        int alreadyProcessed = 0;

        for (LedgerPayment payment : pending) {
            RetryPolicy.AttemptResult attempt = retryPolicy.execute(gateway, payment);
            DeliveryResult result = attempt.result();

            switch (result.kind()) {
                case CREATED -> {
                    ledger.markSent(payment.id(), result.remotePaymentId(), attempt.attempts());
                    created++;
                }
                case ALREADY_PROCESSED -> {
                    ledger.markSent(payment.id(), result.remotePaymentId(), attempt.attempts());
                    alreadyProcessed++;
                }
                case PERMANENT_FAILURE ->
                        ledger.markFailed(payment.id(), result.message(), attempt.attempts());
                case RETRYABLE_FAILURE ->
                        ledger.recordRetryableFailure(payment.id(), result.message(), attempt.attempts());
            }
        }

        return new DeliverySummary(
                created,
                alreadyProcessed,
                previouslySent,
                ledger.countByStatus(importHash, storeId, DeliveryStatus.FAILED),
                ledger.countByStatus(importHash, storeId, DeliveryStatus.PENDING)
        );
    }
}
