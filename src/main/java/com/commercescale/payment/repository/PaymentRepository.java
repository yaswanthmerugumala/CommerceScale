
package com.commercescale.payment.repository;

import com.commercescale.payment.entity.Payment;
import com.commercescale.payment.entity.PaymentStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    Optional<Payment> findByOrderId(Long orderId);

    @EntityGraph(attributePaths = {"order", "order.user"})
    Optional<Payment> findWithOrderAndUserById(Long paymentId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT p
            FROM Payment p
            WHERE p.id = :paymentId
            """)
    Optional<Payment> findByIdForUpdate(
            @Param("paymentId") Long paymentId
    );

    List<PaymentReconciliationCandidate>
    findByStatusAndNextReconciliationAtBeforeOrderByNextReconciliationAtAsc(
            PaymentStatus status,
            java.time.Instant cutoff,
            Pageable pageable
    );

    @Query(value = """
            SELECT *
            FROM payments
            WHERE status = 'PENDING'
              AND next_reconciliation_at <= clock_timestamp()
              AND (
                  reconciliation_lease_until IS NULL
                  OR reconciliation_lease_until <= clock_timestamp()
              )
            ORDER BY next_reconciliation_at ASC, created_at ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Payment> findDuePaymentsForUpdateSkipLocked(
            @Param("batchSize") int batchSize
    );

    @Query(value = """
            SELECT EXISTS (
                SELECT 1
                FROM payments
                WHERE id = :paymentId
                  AND status = 'PENDING'
                  AND reconciliation_claim_token = :claimToken
                  AND reconciliation_lease_until > clock_timestamp()
            )
            """, nativeQuery = true)
    boolean hasValidReconciliationClaim(
            @Param("paymentId") Long paymentId,
            @Param("claimToken") String claimToken
    );

    @Query(value = """
            SELECT clock_timestamp()
            """, nativeQuery = true)
    java.time.Instant getDatabaseCurrentTime();
}
