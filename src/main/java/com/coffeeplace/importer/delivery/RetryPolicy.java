package com.coffeeplace.importer.delivery;

import com.coffeeplace.importer.model.LedgerPayment;

import java.time.Duration;

public final class RetryPolicy {
    private final int maxAttempts;
    private final Duration initialDelay;
    private final Duration maxDelay;
    private final Sleeper sleeper;

    public RetryPolicy(int maxAttempts, Duration initialDelay, Duration maxDelay, Sleeper sleeper) {
        this.maxAttempts = maxAttempts;
        this.initialDelay = initialDelay;
        this.maxDelay = maxDelay;
        this.sleeper = sleeper;
    }

    public AttemptResult execute(PaymentGateway gateway, LedgerPayment payment) {
        DeliveryResult lastResult = null;
        Duration delay = initialDelay;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            lastResult = gateway.send(payment);
            if (lastResult.kind() != DeliveryResult.Kind.RETRYABLE_FAILURE) {
                return new AttemptResult(lastResult, attempt);
            }
            if (attempt < maxAttempts) {
                try {
                    sleeper.sleep(delay.toMillis());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return new AttemptResult(
                            DeliveryResult.retryableFailure("Retry interrupted"),
                            attempt
                    );
                }
                delay = delay.multipliedBy(2);
                if (delay.compareTo(maxDelay) > 0) {
                    delay = maxDelay;
                }
            }
        }
        return new AttemptResult(lastResult, maxAttempts);
    }

    public record AttemptResult(DeliveryResult result, int attempts) {
    }

    @FunctionalInterface
    public interface Sleeper {
        void sleep(long milliseconds) throws InterruptedException;
    }
}

