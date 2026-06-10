package com.coffeeplace.importer.model;

public record DeliverySummary(
        int created,
        int alreadyProcessed,
        int previouslySent,
        int permanentFailures,
        int pendingRetries
) {
    public boolean hasFailures() {
        return permanentFailures > 0 || pendingRetries > 0;
    }
}

