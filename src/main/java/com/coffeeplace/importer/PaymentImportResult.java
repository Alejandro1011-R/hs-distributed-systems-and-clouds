package com.coffeeplace.importer;

import com.coffeeplace.importer.model.DeliverySummary;

public record PaymentImportResult(
        String importHash,
        DeliverySummary summary
) {
}
