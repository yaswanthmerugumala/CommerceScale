
package com.commercescale.payment.service;

import com.commercescale.payment.entity.Payment;
import com.commercescale.payment.repository.PaymentRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class PaymentReconciliationClaimService {

    private final PaymentRepository paymentRepository;
    private final long leaseDurationMs;
    private final int batchSize;

    public PaymentReconciliationClaimService(
            PaymentRepository paymentRepository,
            @Value("${app.payment.reconciliation.lease-duration-ms:120000}")
            long leaseDurationMs,
            @Value("${app.payment.reconciliation.batch-size:50}")
            int batchSize
    ) {
        if (leaseDurationMs <= 0) {
            throw new IllegalArgumentException(
                    "Reconciliation lease duration must be positive"
            );
        }

        if (batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Reconciliation batch size must be positive"
            );
        }

        this.paymentRepository = paymentRepository;
        this.leaseDurationMs = leaseDurationMs;
        this.batchSize = batchSize;
    }

    /**
     * Claims one payment. The transaction commits before the caller
     * performs the provider lookup.
     */
    @Transactional
    public Optional<ClaimedPayment> claimNextDuePayment() {

        List<Payment> payments =
                paymentRepository.findDuePaymentsForUpdateSkipLocked(1);

        if (payments.isEmpty()) {
            return Optional.empty();
        }

        Instant databaseNow =
                paymentRepository.getDatabaseCurrentTime();

        Instant leaseUntil =
                databaseNow.plusMillis(leaseDurationMs);

        Payment payment = payments.get(0);

        String claimToken = UUID.randomUUID().toString();

        payment.claimForReconciliation(
                claimToken,
                leaseUntil
        );

        return Optional.of(
                new ClaimedPayment(
                        payment.getId(),
                        payment.getIdempotencyKey(),
                        claimToken
                )
        );
    }

    /**
     * Retained for existing tests and callers that need to claim
     * multiple payments in one transaction.
     *
     * Production reconciliation should use claimNextDuePayment()
     * and process each payment before claiming the next one.
     */
    @Transactional
    public List<ClaimedPayment> claimDuePayments() {

        List<Payment> payments =
                paymentRepository.findDuePaymentsForUpdateSkipLocked(
                        batchSize
                );

        return payments.stream()
                .map(payment -> {

                    Instant databaseNow =
                            paymentRepository.getDatabaseCurrentTime();

                    Instant leaseUntil =
                            databaseNow.plusMillis(leaseDurationMs);

                    String claimToken =
                            UUID.randomUUID().toString();

                    payment.claimForReconciliation(
                            claimToken,
                            leaseUntil
                    );

                    return new ClaimedPayment(
                            payment.getId(),
                            payment.getIdempotencyKey(),
                            claimToken
                    );
                })
                .toList();
    }

    public int getBatchSize() {
        return batchSize;
    }
}
