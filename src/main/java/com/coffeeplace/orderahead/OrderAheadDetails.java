package com.coffeeplace.orderahead;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderAheadDetails(
        UUID orderId,
        String storeId,
        String customerId,
        String loyaltyCardId,
        List<OrderAheadItem> items,
        BigDecimal totalAmount,
        OrderAheadStatus status,
        DemoScenario scenario,
        int readyDrinks,
        int totalDrinks,
        boolean inventoryReserved,
        boolean paymentCharged,
        boolean refundIssued,
        boolean loyaltyAccrued,
        boolean baristaTicketCreated,
        boolean baristaStarted,
        boolean readyNotified,
        boolean collected,
        boolean cancelRequested,
        Boolean substitutionAccepted,
        boolean escalated,
        boolean wasteApplied,
        int paymentAttempts,
        String idempotencyKey,
        String remotePaymentId,
        String error,
        Instant nextRunAt,
        Instant brewDeadlineAt,
        Instant pickupDeadlineAt,
        Instant substitutionDeadlineAt,
        Instant createdAt,
        Instant updatedAt,
        List<OrderAheadEvent> events
) {
}
