package com.coffeeplace.importer.model;

import java.math.BigDecimal;

public record LedgerPayment(
        long id,
        String importHash,
        int rowNumber,
        String storeId,
        String idempotencyKey,
        String coffeeType,
        BigDecimal price,
        String currency,
        String loyaltyCardId,
        DeliveryStatus status
) {
}

