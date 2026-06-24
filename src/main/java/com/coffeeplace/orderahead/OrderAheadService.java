package com.coffeeplace.orderahead;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class OrderAheadService {
    private static final List<OrderAheadItem> DEMO_ITEMS = List.of(
            new OrderAheadItem("LATTE", 2),
            new OrderAheadItem("COLD_BREW", 1)
    );

    private final OrderAheadRepository repository;
    private final Clock clock;

    public OrderAheadService(OrderAheadRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public OrderAheadReceipt create(CreateOrderRequest request) throws Exception {
        String storeId = required(request.storeId(), "storeId");
        String customerId = required(request.customerId(), "customerId");
        String loyaltyCardId = required(request.loyaltyCardId(), "loyaltyCardId");
        List<OrderAheadItem> items = request.items() == null || request.items().isEmpty()
                ? DEMO_ITEMS
                : List.copyOf(request.items());
        validateItems(items);

        UUID orderId = UUID.randomUUID();
        OrderAheadWorkflowState state = new OrderAheadWorkflowState();
        state.orderId(orderId);
        state.storeId(storeId);
        state.customerId(customerId);
        state.loyaltyCardId(loyaltyCardId);
        state.items(items);
        state.totalDrinks(items.stream().mapToInt(OrderAheadItem::quantity).sum());
        state.readyDrinks(0);
        state.totalAmount(OrderAheadPricing.total(items));
        state.status(OrderAheadStatus.PLACED);
        state.scenario(request.scenario() == null ? DemoScenario.HAPPY_PATH : request.scenario());
        state.idempotencyKey("order-ahead-" + orderId);
        state.nextRunAt(clock.instant());
        repository.create(state);
        return new OrderAheadReceipt(orderId, state.status(), statusUrl(orderId));
    }

    public OrderAheadReceipt createDemo(DemoScenario scenario) throws Exception {
        return create(new CreateOrderRequest(
                "store-london-01",
                "customer-demo-01",
                "loyalty-demo-01",
                DEMO_ITEMS,
                scenario
        ));
    }

    public Optional<OrderAheadDetails> status(UUID orderId) throws Exception {
        return repository.findDetails(orderId);
    }

    public boolean baristaStarted(UUID orderId) throws Exception {
        return repository.signalBaristaStarted(orderId);
    }

    public boolean drinkReady(UUID orderId, int quantity) throws Exception {
        return repository.signalDrinkReady(orderId, Math.max(1, quantity));
    }

    public boolean collected(UUID orderId) throws Exception {
        return repository.signalCollected(orderId);
    }

    public boolean cancel(UUID orderId) throws Exception {
        return repository.signalCancel(orderId);
    }

    public boolean substitution(UUID orderId, boolean accepted) throws Exception {
        return repository.signalSubstitution(orderId, accepted);
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }

    private static void validateItems(List<OrderAheadItem> items) {
        for (OrderAheadItem item : items) {
            if (item.quantity() < 1) {
                throw new IllegalArgumentException("Item quantity must be positive");
            }
            if (!OrderAheadPricing.knownCoffeeType(item.coffeeType())) {
                throw new IllegalArgumentException("Unknown coffee type: " + item.coffeeType());
            }
        }
    }

    private static String statusUrl(UUID orderId) {
        return "/api/v1/order-ahead/orders/" + orderId;
    }
}
