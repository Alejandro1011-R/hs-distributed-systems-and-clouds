package com.coffeeplace.orderahead;

import java.util.List;

public record CreateOrderRequest(
        String storeId,
        String customerId,
        String loyaltyCardId,
        List<OrderAheadItem> items,
        DemoScenario scenario
) {
}
