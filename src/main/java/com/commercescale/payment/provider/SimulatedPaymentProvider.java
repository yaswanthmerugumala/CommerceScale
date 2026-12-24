
package com.commercescale.payment.provider;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import static com.commercescale.payment.provider.PaymentProvider.PaymentResult;
import static com.commercescale.payment.provider.PaymentProvider.PaymentResult.Outcome;

@Component
public class SimulatedPaymentProvider implements PaymentProvider {

    private final boolean simulateFailure;

    private final ConcurrentMap<String, PaymentResult> payments =
            new ConcurrentHashMap<>();

    public SimulatedPaymentProvider(
            @Value("${app.payment.simulate-failure:false}")
            boolean simulateFailure
    ) {
        this.simulateFailure = simulateFailure;
    }

    @Override
    public PaymentResult processPayment(String idempotencyKey) {

        validateIdempotencyKey(idempotencyKey);

        return payments.computeIfAbsent(
                idempotencyKey,
                this::createPaymentResult
        );
    }

    @Override
    public PaymentResult lookupPayment(String idempotencyKey) {

        validateIdempotencyKey(idempotencyKey);

        return payments.getOrDefault(
                idempotencyKey,
                new PaymentResult(
                        Outcome.UNKNOWN,
                        null,
                        "Payment not found in simulated provider"
                )
        );
    }

    private PaymentResult createPaymentResult(String idempotencyKey) {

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

    private void validateIdempotencyKey(String idempotencyKey) {

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException(
                    "Provider idempotency key is required"
            );
        }
    }
}
