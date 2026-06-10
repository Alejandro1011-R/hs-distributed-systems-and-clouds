package com.coffeeplace.importer.delivery;

public record DeliveryResult(Kind kind, String remotePaymentId, String message) {
    public enum Kind {
        CREATED,
        ALREADY_PROCESSED,
        RETRYABLE_FAILURE,
        PERMANENT_FAILURE
    }

    public static DeliveryResult created(String paymentId) {
        return new DeliveryResult(Kind.CREATED, paymentId, null);
    }

    public static DeliveryResult alreadyProcessed(String paymentId) {
        return new DeliveryResult(Kind.ALREADY_PROCESSED, paymentId, null);
    }

    public static DeliveryResult retryableFailure(String message) {
        return new DeliveryResult(Kind.RETRYABLE_FAILURE, null, message);
    }

    public static DeliveryResult permanentFailure(String message) {
        return new DeliveryResult(Kind.PERMANENT_FAILURE, null, message);
    }
}

