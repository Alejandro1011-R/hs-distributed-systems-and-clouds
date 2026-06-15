package com.coffeeplace.importer.async;

import com.coffeeplace.importer.model.LedgerPayment;
import com.coffeeplace.importer.model.PaymentRow;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AsyncPaymentImportServiceTest {
    @Test
    void storesTheWholeBulkBeforeReturningTheRequestId() throws Exception {
        AtomicReference<UUID> storedRequestId = new AtomicReference<>();
        AtomicReference<List<PaymentRow>> storedRows = new AtomicReference<>();
        AsyncImportRepository repository = new StubRepository() {
            @Override
            public void createImport(
                    UUID requestId,
                    String importHash,
                    String sourceName,
                    String storeId,
                    List<PaymentRow> rows
            ) {
                storedRequestId.set(requestId);
                storedRows.set(rows);
                assertEquals("closing.csv", sourceName);
                assertEquals("store-1", storeId);
            }
        };
        AsyncPaymentImportService service = new AsyncPaymentImportService(repository);
        byte[] csv = """
                coffee_type,price,currency,loyalty_card_id
                LATTE,3.50,EUR,card-1
                ESPRESSO,2.20,EUR,card-2
                """.getBytes();

        AsyncImportReceipt receipt = service.submit(csv, "closing.csv", "store-1");

        assertEquals(storedRequestId.get(), receipt.requestId());
        assertEquals(2, storedRows.get().size());
        assertEquals(ImportRequestStatus.PENDING, receipt.status());
        assertTrue(receipt.statusUrl().endsWith(receipt.requestId().toString()));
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
        public Optional<AsyncImportStatus> findStatus(UUID requestId) {
            return Optional.of(new AsyncImportStatus(
                    requestId,
                    ImportRequestStatus.PENDING,
                    0,
                    0,
                    0,
                    Instant.EPOCH,
                    Instant.EPOCH,
                    null
            ));
        }

        @Override
        public Optional<ClaimedImport> claimNext(
                int shardIndex,
                String workerId,
                Duration lease
        ) {
            return Optional.empty();
        }

        @Override
        public List<LedgerPayment> findPendingPayments(int shardIndex, UUID requestId) {
            return List.of();
        }

        @Override
        public void markPaymentSent(
                int shardIndex,
                long paymentId,
                String remotePaymentId,
                int attempts
        ) {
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
        public ImportRequestStatus finishProcessing(
                int shardIndex,
                UUID requestId,
                Duration retryDelay
        ) {
            return ImportRequestStatus.DONE;
        }

        @Override
        public int shardIndex(UUID requestId) {
            return 0;
        }
    }
}
