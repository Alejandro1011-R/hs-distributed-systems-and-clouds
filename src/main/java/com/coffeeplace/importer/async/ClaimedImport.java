package com.coffeeplace.importer.async;

import java.util.UUID;

public record ClaimedImport(
        UUID requestId,
        String storeId
) {
}
