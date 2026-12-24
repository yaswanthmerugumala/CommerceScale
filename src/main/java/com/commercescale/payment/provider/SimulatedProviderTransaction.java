package com.commercescale.payment.provider;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(
        name = "simulated_provider_transactions",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_simulated_provider_idempotency_key",
                        columnNames = "idempotency_key"
                ),
                @UniqueConstraint(
                        name = "uk_simulated_provider_reference",
                        columnNames = "provider_reference"
                )
        }
)
public class SimulatedProviderTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "idempotency_key", nullable = false, length = 100)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentProvider.PaymentResult.Outcome outcome;

    @Column(name = "provider_reference", length = 100)
    private String providerReference;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected SimulatedProviderTransaction() {
    }

    public Long getId() {
        return id;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public PaymentProvider.PaymentResult.Outcome getOutcome() {
        return outcome;
    }

    public String getProviderReference() {
        return providerReference;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}