package com.coffeeplace.importer.delivery;

import com.coffeeplace.importer.ledger.PaymentLedger;
import com.coffeeplace.importer.model.DeliverySummary;
import com.coffeeplace.importer.model.PaymentRow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PaymentDeliveryServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void successfulPaymentIsNotSentAgainOnTheNextExecution() throws Exception {
        AtomicInteger gatewayCalls = new AtomicInteger();
        PaymentGateway gateway = payment -> {
            gatewayCalls.incrementAndGet();
            return DeliveryResult.created("remote-1");
        };
        RetryPolicy retryPolicy = new RetryPolicy(
                3,
                Duration.ZERO,
                Duration.ZERO,
                ignored -> {
                }
        );

        try (PaymentLedger ledger = new PaymentLedger(tempDir.resolve("ledger.db"))) {
            ledger.initialize();
            ledger.importRows(
                    "hash",
                    "payments.csv",
                    "store-1",
                    List.of(new PaymentRow(
                            2,
                            "LATTE",
                            new BigDecimal("3.50"),
                            "EUR",
                            "card-1"
                    ))
            );
            PaymentDeliveryService service = new PaymentDeliveryService(
                    ledger,
                    gateway,
                    retryPolicy
            );

            DeliverySummary firstRun = service.deliverPending("hash", "store-1");
            DeliverySummary secondRun = service.deliverPending("hash", "store-1");

            assertEquals(1, firstRun.created());
            assertEquals(1, secondRun.previouslySent());
            assertEquals(1, gatewayCalls.get());
        }
    }
}
