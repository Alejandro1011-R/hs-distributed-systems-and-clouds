package com.coffeeplace.importer.async;

import java.time.Instant;
import java.util.UUID;

public record AsyncImportStatus(
        UUID requestId,
        ImportRequestStatus status,
        int totalPayments,
        int processedPayments,
        int failedPayments,
        Instant createdAt,
        Instant updatedAt,
        String error
) {
}
