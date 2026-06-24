package com.coffeeplace.orderahead;

public enum DemoScenario {
    HAPPY_PATH,
    PAYMENT_TIMEOUT_THEN_SUCCESS,
    PAYMENT_DECLINED,
    OUT_OF_STOCK,
    CANCEL_BEFORE_MADE,
    PICKUP_EXPIRES,
    SLOW_BARISTA
}
