package com.coffeeplace.orderahead;

import java.util.UUID;

public record WorkflowClaim(
        UUID orderId
) {
}
