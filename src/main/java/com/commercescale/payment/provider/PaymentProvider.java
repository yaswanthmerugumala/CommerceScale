
package com.commercescale.payment.provider;

public interface PaymentProvider {

    PaymentResult processPayment(String idempotencyKey);

    /**
     * Queries an existing payment without initiating a new charge.
     */
    PaymentResult lookupPayment(String idempotencyKey);

    record PaymentResult(
            Outcome outcome,
            String providerReference,
            String failureReason
    ) {
        public enum Outcome {
            APPROVED,
            DECLINED,
            UNKNOWN
        }
    }
}
