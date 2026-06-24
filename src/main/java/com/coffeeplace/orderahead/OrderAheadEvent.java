package com.coffeeplace.orderahead;

import java.time.Instant;

public record OrderAheadEvent(
        Instant eventTime,
        String eventType,
        String message
) {
}
