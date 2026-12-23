package com.commercescale.payment.provider;

public interface PaymentProvider {

    PaymentResult processPayment();

    PaymentResult processFailedPayment(String failureReason);

    record PaymentResult(
            boolean successful,
            String providerReference,
            String failureReason
    ) {
    }
}
