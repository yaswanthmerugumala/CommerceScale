
package com.commercescale.payment.service;

import com.commercescale.payment.entity.Payment;
import com.commercescale.payment.entity.PaymentStatus;
import com.commercescale.payment.repository.PaymentRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class PaymentReconciliationRetryService {

    private final PaymentRepository paymentRepository;
    private final long retryDelayMs;

    public PaymentReconciliationRetryService(
            PaymentRepository paymentRepository,
            @Value("${app.payment.reconciliation.retry-delay-ms:120000}")
            long retryDelayMs
    ) {
        if (retryDelayMs <= 0) {
            throw new IllegalArgumentException(
                    "Reconciliation retry delay must be positive"
            );
        }

        this.paymentRepository = paymentRepository;
        this.retryDelayMs = retryDelayMs;
    }

    @Transactional
    public boolean scheduleRetry(
            Long paymentId,
            String claimToken
    ) {
        if (paymentId == null || paymentId <= 0) {
            throw new IllegalArgumentException(
                    "Valid payment ID is required"
            );
        }

        if (claimToken == null || claimToken.isBlank()) {
            throw new IllegalArgumentException(
                    "Reconciliation claim token is required"
            );
        }

        return paymentRepository.findByIdForUpdate(paymentId)
                .map(payment -> {

                    if (payment.getStatus() != PaymentStatus.PENDING
                            || !payment.ownsReconciliationClaim(claimToken)
                            || !paymentRepository.hasValidReconciliationClaim(
                            paymentId,
                            claimToken
                    )) {
                        return false;
                    }

                    // Calculate retry time using PostgreSQL's clock.
                    Instant databaseNow =
                            paymentRepository.getDatabaseCurrentTime();

                    Instant nextAttemptAt =
                            databaseNow.plusMillis(retryDelayMs);

                    payment.scheduleNextReconciliation(nextAttemptAt);
                    payment.releaseReconciliationClaim();

                    return true;
                })
                .orElse(false);
    }
}
