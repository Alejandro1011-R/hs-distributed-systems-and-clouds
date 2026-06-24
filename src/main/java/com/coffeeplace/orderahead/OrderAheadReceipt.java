package com.coffeeplace.orderahead;

import java.util.UUID;

public record OrderAheadReceipt(
        UUID orderId,
        OrderAheadStatus status,
        String statusUrl
) {
}
