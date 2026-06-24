package com.coffeeplace.orderahead;

import java.math.BigDecimal;
import java.util.Map;

public final class OrderAheadPricing {
    private static final Map<String, BigDecimal> PRICES = Map.ofEntries(
            Map.entry("ESPRESSO", new BigDecimal("2.20")),
            Map.entry("DOUBLE_ESPRESSO", new BigDecimal("3.00")),
            Map.entry("AMERICANO", new BigDecimal("2.80")),
            Map.entry("LATTE", new BigDecimal("3.50")),
            Map.entry("CAPPUCCINO", new BigDecimal("3.40")),
            Map.entry("FLAT_WHITE", new BigDecimal("3.60")),
            Map.entry("MOCHA", new BigDecimal("3.80")),
            Map.entry("CORTADO", new BigDecimal("2.70")),
            Map.entry("MACCHIATO", new BigDecimal("2.60")),
            Map.entry("COLD_BREW", new BigDecimal("4.00"))
    );

    private OrderAheadPricing() {
    }

    public static BigDecimal total(Iterable<OrderAheadItem> items) {
        BigDecimal total = BigDecimal.ZERO;
        for (OrderAheadItem item : items) {
            total = total.add(price(item.coffeeType()).multiply(BigDecimal.valueOf(item.quantity())));
        }
        return total;
    }

    public static BigDecimal price(String coffeeType) {
        BigDecimal price = PRICES.get(coffeeType);
        if (price == null) {
            throw new IllegalArgumentException("Unknown coffee type: " + coffeeType);
        }
        return price;
    }

    public static boolean knownCoffeeType(String coffeeType) {
        return PRICES.containsKey(coffeeType);
    }
}
