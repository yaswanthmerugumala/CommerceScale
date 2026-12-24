
package com.commercescale.payment.provider;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static com.commercescale.payment.provider.PaymentProvider.PaymentResult;
import static com.commercescale.payment.provider.PaymentProvider.PaymentResult.Outcome;

@Component
public class SimulatedPaymentProvider implements PaymentProvider {

    private static final String UNKNOWN_REASON =
            "Payment not found in simulated provider";

    private final boolean simulateFailure;
    private final SimulatedProviderTransactionRepository repository;

    public SimulatedPaymentProvider(
            @Value("${app.payment.simulate-failure:false}")
            boolean simulateFailure,
            SimulatedProviderTransactionRepository repository
    ) {
        this.simulateFailure = simulateFailure;
        this.repository = repository;
    }

    @Override
    @Transactional
    public PaymentResult processPayment(String idempotencyKey) {

        String key = validateIdempotencyKey(idempotencyKey);

        PaymentResult proposedResult = createPaymentResult(key);

        repository.insertIfAbsent(
                key,
                proposedResult.outcome().name(),
                proposedResult.providerReference(),
                proposedResult.failureReason()
        );

        return repository.findByIdempotencyKey(key)
                .map(this::toPaymentResult)
                .orElseThrow(() -> new IllegalStateException(
                        "Provider transaction was not persisted"
                ));
    }

    @Override
    @Transactional(readOnly = true)
    public PaymentResult lookupPayment(String idempotencyKey) {

        String key = validateIdempotencyKey(idempotencyKey);

        return repository.findByIdempotencyKey(key)
                .map(this::toPaymentResult)
                .orElseGet(() -> new PaymentResult(
                        Outcome.UNKNOWN,
                        null,
                        UNKNOWN_REASON
                ));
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

    private PaymentResult toPaymentResult(
            SimulatedProviderTransaction transaction
    ) {
        return new PaymentResult(
                transaction.getOutcome(),
                transaction.getProviderReference(),
                transaction.getFailureReason()
        );
    }

    private String validateIdempotencyKey(String idempotencyKey) {

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException(
                    "Provider idempotency key is required"
            );
        }

        String normalizedKey = idempotencyKey.trim();

        if (normalizedKey.length() > 100) {
            throw new IllegalArgumentException(
                    "Provider idempotency key cannot exceed 100 characters"
            );
        }

        return normalizedKey;
    }
}
