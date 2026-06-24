package com.coffeeplace.orderahead;

public enum OrderAheadStatus {
    PLACED,
    VALIDATING,
    RESERVING_INVENTORY,
    WAITING_SUBSTITUTION,
    TAKING_PAYMENT,
    WAITING_BARISTA_START,
    MAKING,
    READY_FOR_PICKUP,
    COMPLETED,
    CANCELLED,
    FAILED,
    ABANDONED;

    public boolean terminal() {
        return switch (this) {
            case COMPLETED, CANCELLED, FAILED, ABANDONED -> true;
            default -> false;
        };
    }
}
