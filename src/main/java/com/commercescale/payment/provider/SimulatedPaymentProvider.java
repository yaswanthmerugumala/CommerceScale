
package com.commercescale.payment.provider;

import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class SimulatedPaymentProvider {

    public PaymentResult processPayment() {
        String providerReference =
                "SIM-" + UUID.randomUUID();

        return new PaymentResult(
                true,
                providerReference,
                null
        );
    }

    public PaymentResult processFailedPayment(String failureReason) {
        return new PaymentResult(
                false,
                null,
                failureReason
        );
    }

    public record PaymentResult(
            boolean successful,
            String providerReference,
            String failureReason
    ) {
    }
}
