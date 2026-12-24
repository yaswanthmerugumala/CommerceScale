package com.commercescale.payment.provider;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface SimulatedProviderTransactionRepository
        extends JpaRepository<SimulatedProviderTransaction, Long> {

    Optional<SimulatedProviderTransaction> findByIdempotencyKey(
            String idempotencyKey
    );

    @Modifying
    @Query(value = """
            INSERT INTO simulated_provider_transactions (
                idempotency_key,
                outcome,
                provider_reference,
                failure_reason,
                created_at
            )
            VALUES (
                :idempotencyKey,
                :outcome,
                :providerReference,
                :failureReason,
                CURRENT_TIMESTAMP
            )
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("idempotencyKey") String idempotencyKey,
            @Param("outcome") String outcome,
            @Param("providerReference") String providerReference,
            @Param("failureReason") String failureReason
    );
}