package com.commercescale.payment.provider;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static com.commercescale.payment.provider.PaymentProvider.PaymentResult;
import static com.commercescale.payment.provider.PaymentProvider.PaymentResult.Outcome;

@Component
public class SimulatedPaymentProvider implements PaymentProvider {

    private final boolean simulateFailure;

    public SimulatedPaymentProvider(
            @Value("${app.payment.simulate-failure:false}")
            boolean simulateFailure
    ) {
        this.simulateFailure = simulateFailure;
    }

    @Override
    public PaymentResult processPayment(String idempotencyKey) {

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException(
                    "Provider idempotency key is required"
            );
        }

        if (simulateFailure) {
            return new PaymentResult(
                    Outcome.DECLINED,
                    null,
                    "Simulated payment failure"
            );
        }

        String providerReference = "SIM-" + UUID.nameUUIDFromBytes(
                ("CommerceScale:" + idempotencyKey)
                        .getBytes(StandardCharsets.UTF_8)
        );

        return new PaymentResult(
                Outcome.APPROVED,
                providerReference,
                null
        );
    }
}