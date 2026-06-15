package com.coffeeplace.importer.async;

import java.util.UUID;

public record AsyncImportReceipt(
        UUID requestId,
        ImportRequestStatus status,
        String statusUrl
) {
}
