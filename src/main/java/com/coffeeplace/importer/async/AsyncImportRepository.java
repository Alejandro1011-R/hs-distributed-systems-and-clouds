package com.coffeeplace.importer.async;

import com.coffeeplace.importer.model.LedgerPayment;
import com.coffeeplace.importer.model.PaymentRow;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AsyncImportRepository {
    int shardCount();

    void initialize() throws Exception;

    void createImport(
            UUID requestId,
            String importHash,
            String sourceName,
            String storeId,
            List<PaymentRow> rows
    ) throws Exception;

    Optional<AsyncImportStatus> findStatus(UUID requestId) throws Exception;

    Optional<ClaimedImport> claimNext(
            int shardIndex,
            String workerId,
            Duration lease
    ) throws Exception;

    List<LedgerPayment> findPendingPayments(int shardIndex, UUID requestId) throws Exception;

    void markPaymentSent(
            int shardIndex,
            long paymentId,
            String remotePaymentId,
            int attempts
    ) throws Exception;

    void markPaymentFailed(
            int shardIndex,
            long paymentId,
            String error,
            int attempts
    ) throws Exception;

    void recordRetryableFailure(
            int shardIndex,
            long paymentId,
            String error,
            int attempts
    ) throws Exception;

    ImportRequestStatus finishProcessing(
            int shardIndex,
            UUID requestId,
            Duration retryDelay
    ) throws Exception;

    int shardIndex(UUID requestId);
}
