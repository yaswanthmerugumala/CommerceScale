package com.commercescale.payment.provider;

import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class SimulatedPaymentProvider implements PaymentProvider {

    @Override
    public PaymentResult processPayment() {
        String providerReference =
                "SIM-" + UUID.randomUUID();

        return new PaymentResult(
                true,
                providerReference,
                null
        );
    }

    @Override
    public PaymentResult processFailedPayment(String failureReason) {
        return new PaymentResult(
                false,
                null,
                failureReason
        );
    }
}