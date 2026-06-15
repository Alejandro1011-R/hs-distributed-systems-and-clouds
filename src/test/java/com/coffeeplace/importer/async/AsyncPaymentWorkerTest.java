package com.coffeeplace.importer.async;

import com.coffeeplace.importer.delivery.DeliveryResult;
import com.coffeeplace.importer.delivery.PaymentGateway;
import com.coffeeplace.importer.delivery.RetryPolicy;
import com.coffeeplace.importer.model.DeliveryStatus;
import com.coffeeplace.importer.model.LedgerPayment;
import com.coffeeplace.importer.model.PaymentRow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AsyncPaymentWorkerTest {
    @Test
    void processesClaimedPaymentsAndMarksTheRequestDone() throws Exception {
        UUID requestId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        AtomicBoolean claimed = new AtomicBoolean();
        AtomicInteger sentPayments = new AtomicInteger();
        AtomicInteger finishedRequests = new AtomicInteger();
        AsyncImportRepository repository = new StubRepository() {
            @Override
            public Optional<ClaimedImport> claimNext(
                    int shardIndex,
                    String workerId,
                    Duration lease
            ) {
                return claimed.compareAndSet(false, true)
                        ? Optional.of(new ClaimedImport(requestId, "store-1"))
                        : Optional.empty();
            }

            @Override
            public List<LedgerPayment> findPendingPayments(int shardIndex, UUID id) {
                return List.of(payment(1), payment(2));
            }

            @Override
            public void markPaymentSent(
                    int shardIndex,
                    long paymentId,
                    String remotePaymentId,
                    int attempts
            ) {
                sentPayments.incrementAndGet();
            }

            @Override
            public ImportRequestStatus finishProcessing(
                    int shardIndex,
                    UUID id,
                    Duration retryDelay
            ) {
                finishedRequests.incrementAndGet();
                return ImportRequestStatus.DONE;
            }
        };
        PaymentGateway gateway = payment -> DeliveryResult.created("remote-" + payment.id());
        RetryPolicy retryPolicy = new RetryPolicy(
                1,
                Duration.ZERO,
                Duration.ZERO,
                ignored -> {
                }
        );

        try (AsyncPaymentWorker worker = new AsyncPaymentWorker(
                repository,
                gateway,
                retryPolicy,
                Duration.ofSeconds(1),
                Duration.ofMinutes(1),
                Duration.ofSeconds(1)
        )) {
            assertTrue(worker.runOnce(0));
        }

        assertEquals(2, sentPayments.get());
        assertEquals(1, finishedRequests.get());
    }

    private static LedgerPayment payment(long id) {
        return new LedgerPayment(
                id,
                "request",
                Math.toIntExact(id + 1),
                "store-1",
                UUID.randomUUID().toString(),
                "LATTE",
                new BigDecimal("3.50"),
                "EUR",
                "card-1",
                DeliveryStatus.PENDING
        );
    }

    private abstract static class StubRepository implements AsyncImportRepository {
        @Override
        public int shardCount() {
            return 2;
        }

        @Override
        public void initialize() {
        }

        @Override
        public void createImport(
                UUID requestId,
                String importHash,
                String sourceName,
                String storeId,
                List<PaymentRow> rows
        ) {
        }

        @Override
        public Optional<AsyncImportStatus> findStatus(UUID requestId) {
            return Optional.empty();
        }

        @Override
        public void markPaymentFailed(
                int shardIndex,
                long paymentId,
                String error,
                int attempts
        ) {
        }

        @Override
        public void recordRetryableFailure(
                int shardIndex,
                long paymentId,
                String error,
                int attempts
        ) {
        }

        @Override
        public int shardIndex(UUID requestId) {
            return 0;
        }
    }
}
