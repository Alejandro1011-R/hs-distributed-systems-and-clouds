package com.coffeeplace.importer.delivery;

import com.coffeeplace.importer.model.DeliveryStatus;
import com.coffeeplace.importer.model.LedgerPayment;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RetryPolicyTest {
    private final LedgerPayment payment = new LedgerPayment(
            1,
            "hash",
            2,
            "store-1",
            "stable-key",
            "LATTE",
            new BigDecimal("3.50"),
            "EUR",
            "card-1",
            DeliveryStatus.PENDING
    );

    @Test
    void retriesTemporaryFailuresAndKeepsTheSamePayment() {
        Queue<DeliveryResult> results = new ArrayDeque<>();
        results.add(DeliveryResult.retryableFailure("timeout"));
        results.add(DeliveryResult.retryableFailure("HTTP 500"));
        results.add(DeliveryResult.created("remote-1"));
        AtomicInteger sleeps = new AtomicInteger();
        PaymentGateway gateway = ignored -> results.remove();
        RetryPolicy policy = new RetryPolicy(
                5,
                Duration.ofMillis(1),
                Duration.ofMillis(8),
                ignored -> sleeps.incrementAndGet()
        );

        RetryPolicy.AttemptResult result = policy.execute(gateway, payment);

        assertEquals(DeliveryResult.Kind.CREATED, result.result().kind());
        assertEquals(3, result.attempts());
        assertEquals(2, sleeps.get());
    }

    @Test
    void doesNotRetryPermanentFailure() {
        AtomicInteger calls = new AtomicInteger();
        PaymentGateway gateway = ignored -> {
            calls.incrementAndGet();
            return DeliveryResult.permanentFailure("HTTP 400");
        };
        RetryPolicy policy = new RetryPolicy(
                5,
                Duration.ZERO,
                Duration.ZERO,
                ignored -> {
                }
        );

        RetryPolicy.AttemptResult result = policy.execute(gateway, payment);

        assertEquals(DeliveryResult.Kind.PERMANENT_FAILURE, result.result().kind());
        assertEquals(1, calls.get());
    }
}

