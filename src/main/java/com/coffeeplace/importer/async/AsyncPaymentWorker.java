package com.coffeeplace.importer.async;

import com.coffeeplace.importer.delivery.DeliveryResult;
import com.coffeeplace.importer.delivery.PaymentGateway;
import com.coffeeplace.importer.delivery.RetryPolicy;
import com.coffeeplace.importer.model.LedgerPayment;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class AsyncPaymentWorker implements AutoCloseable {
    private final AsyncImportRepository repository;
    private final PaymentGateway gateway;
    private final RetryPolicy retryPolicy;
    private final Duration pollInterval;
    private final Duration lease;
    private final Duration retryDelay;
    private final String workerId;
    private final ScheduledExecutorService scheduler;

    public AsyncPaymentWorker(
            AsyncImportRepository repository,
            PaymentGateway gateway,
            RetryPolicy retryPolicy,
            Duration pollInterval,
            Duration lease,
            Duration retryDelay
    ) {
        this.repository = repository;
        this.gateway = gateway;
        this.retryPolicy = retryPolicy;
        this.pollInterval = pollInterval;
        this.lease = lease;
        this.retryDelay = retryDelay;
        this.workerId = UUID.randomUUID().toString();
        this.scheduler = Executors.newScheduledThreadPool(repository.shardCount(), runnable -> {
            Thread thread = new Thread(runnable, "async-payment-worker");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void start() {
        for (int shardIndex = 0; shardIndex < repository.shardCount(); shardIndex++) {
            int currentShard = shardIndex;
            scheduler.scheduleWithFixedDelay(
                    () -> runShardSafely(currentShard),
                    0,
                    pollInterval.toMillis(),
                    TimeUnit.MILLISECONDS
            );
        }
    }

    public boolean runOnce(int shardIndex) throws Exception {
        return repository.claimNext(shardIndex, workerId, lease)
                .map(claimed -> {
                    try {
                        process(shardIndex, claimed);
                        return true;
                    } catch (Exception e) {
                        releaseForRetry(shardIndex, claimed.requestId(), e);
                        return true;
                    }
                })
                .orElse(false);
    }

    private void process(int shardIndex, ClaimedImport claimed) throws Exception {
        List<LedgerPayment> payments = repository.findPendingPayments(
                shardIndex,
                claimed.requestId()
        );
        for (LedgerPayment payment : payments) {
            RetryPolicy.AttemptResult attempt = retryPolicy.execute(gateway, payment);
            DeliveryResult result = attempt.result();
            switch (result.kind()) {
                case CREATED, ALREADY_PROCESSED -> repository.markPaymentSent(
                        shardIndex,
                        payment.id(),
                        result.remotePaymentId(),
                        attempt.attempts()
                );
                case PERMANENT_FAILURE -> repository.markPaymentFailed(
                        shardIndex,
                        payment.id(),
                        result.message(),
                        attempt.attempts()
                );
                case RETRYABLE_FAILURE -> repository.recordRetryableFailure(
                        shardIndex,
                        payment.id(),
                        result.message(),
                        attempt.attempts()
                );
            }
        }
        repository.finishProcessing(shardIndex, claimed.requestId(), retryDelay);
    }

    private void releaseForRetry(int shardIndex, UUID requestId, Exception error) {
        System.err.printf(
                "Worker %s failed request %s on shard %d: %s%n",
                workerId,
                requestId,
                shardIndex,
                error.getMessage()
        );
        try {
            repository.finishProcessing(shardIndex, requestId, retryDelay);
        } catch (Exception releaseError) {
            System.err.printf(
                    "Could not release request %s on shard %d: %s%n",
                    requestId,
                    shardIndex,
                    releaseError.getMessage()
            );
        }
    }

    private void runShardSafely(int shardIndex) {
        try {
            while (runOnce(shardIndex)) {
                // Drain the shard queue before sleeping.
            }
        } catch (Exception e) {
            System.err.printf(
                    "Worker %s could not poll shard %d: %s%n",
                    workerId,
                    shardIndex,
                    e.getMessage()
            );
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
