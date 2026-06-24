package com.coffeeplace.orderahead;

public record PaymentActivityResult(
        Kind kind,
        String remotePaymentId,
        String message
) {
    public enum Kind {
        SUCCESS,
        RETRYABLE_FAILURE,
        PERMANENT_FAILURE
    }

    public static PaymentActivityResult success(String remotePaymentId) {
        return new PaymentActivityResult(Kind.SUCCESS, remotePaymentId, null);
    }

    public static PaymentActivityResult retryableFailure(String message) {
        return new PaymentActivityResult(Kind.RETRYABLE_FAILURE, null, message);
    }

    public static PaymentActivityResult permanentFailure(String message) {
        return new PaymentActivityResult(Kind.PERMANENT_FAILURE, null, message);
    }
}
