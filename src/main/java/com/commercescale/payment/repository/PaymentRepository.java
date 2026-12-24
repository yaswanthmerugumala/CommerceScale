
package com.commercescale.payment.repository;

import com.commercescale.payment.entity.Payment;
import com.commercescale.payment.entity.PaymentStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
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
            Instant cutoff,
            Pageable pageable
    );
}
