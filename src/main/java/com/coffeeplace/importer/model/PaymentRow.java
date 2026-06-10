package com.coffeeplace.importer.model;

import java.math.BigDecimal;

public record PaymentRow(
        int rowNumber,
        String coffeeType,
        BigDecimal price,
        String currency,
        String loyaltyCardId
) {
}

