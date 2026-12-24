
package com.commercescale.payment.service;

import com.commercescale.payment.entity.PaymentStatus;
import com.commercescale.payment.provider.PaymentProvider;
import com.commercescale.payment.provider.PaymentProvider.PaymentResult;
import com.commercescale.payment.repository.PaymentReconciliationCandidate;
import com.commercescale.payment.repository.PaymentRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Service
public class PaymentReconciliationService {

    private static final Logger log =
            LoggerFactory.getLogger(PaymentReconciliationService.class);

    private final PaymentRepository paymentRepository;
    private final PaymentProvider paymentProvider;
    private final PaymentFinalizationService finalizationService;
    private final PaymentReconciliationRetryService retryService;
    private final Duration retryDelay;
    private final int batchSize;

    public PaymentReconciliationService(
            PaymentRepository paymentRepository,
            PaymentProvider paymentProvider,
            PaymentFinalizationService finalizationService,
            PaymentReconciliationRetryService retryService,
            @Value("${app.payment.reconciliation.stale-after-ms:120000}")
            long staleAfterMs,
            @Value("${app.payment.reconciliation.retry-delay-ms:120000}")
            long retryDelayMs,
            @Value("${app.payment.reconciliation.batch-size:50}")
            int batchSize
    ) {

        if (staleAfterMs <= 0 || retryDelayMs <= 0) {
            throw new IllegalArgumentException(
                    "Reconciliation thresholds must be positive"
            );
        }

        if (batchSize <= 0 || batchSize > 500) {
            throw new IllegalArgumentException(
                    "Payment reconciliation batch size must be between 1 and 500"
            );
        }

        this.paymentRepository = paymentRepository;
        this.paymentProvider = paymentProvider;
        this.finalizationService = finalizationService;
        this.retryService = retryService;
        this.retryDelay = Duration.ofMillis(retryDelayMs);
        this.batchSize = batchSize;
    }

    public void reconcileStalePayments() {

        // Initial eligibility and subsequent retry eligibility are both
        // represented by next_reconciliation_at.
        Instant cutoff = Instant.now();

        List<PaymentReconciliationCandidate> candidates =
                paymentRepository
                        .findByStatusAndNextReconciliationAtBeforeOrderByNextReconciliationAtAsc(
                                PaymentStatus.PENDING,
                                cutoff,
                                PageRequest.of(0, batchSize)
                        );

        if (candidates.isEmpty()) {
            return;
        }

        log.info(
                "Starting payment reconciliation for {} due payments",
                candidates.size()
        );

        int finalized = 0;
        int unresolved = 0;
        int errors = 0;

        for (PaymentReconciliationCandidate candidate : candidates) {

            try {
                // This is a read-only provider lookup.
                // It must never initiate another charge.
                PaymentResult result = paymentProvider.lookupPayment(
                        candidate.getIdempotencyKey()
                );

                if (result == null
                        || result.outcome() == null
                        || result.outcome() == PaymentResult.Outcome.UNKNOWN) {

                    scheduleRetry(candidate, "Provider status is unknown");
                    unresolved++;
                    continue;
                }

                finalizationService.finalizePayment(
                        candidate.getId(),
                        result
                );

                finalized++;

            } catch (Exception exception) {

                errors++;

                log.error(
                        "Payment reconciliation failed for payment {}",
                        candidate.getId(),
                        exception
                );

                scheduleRetry(
                        candidate,
                        "Provider lookup or finalization failed"
                );
            }
        }

        log.info(
                "Payment reconciliation completed. Finalized: {}, unresolved: {}, errors: {}",
                finalized,
                unresolved,
                errors
        );
    }

    private void scheduleRetry(
            PaymentReconciliationCandidate candidate,
            String reason
    ) {

        try {
            Instant nextAttemptAt = Instant.now().plus(retryDelay);

            retryService.scheduleRetry(
                    candidate.getId(),
                    nextAttemptAt
            );

            log.info(
                    "Scheduled next reconciliation for payment {} at {}. Reason: {}",
                    candidate.getId(),
                    nextAttemptAt,
                    reason
            );

        } catch (Exception exception) {
            log.error(
                    "Failed to schedule next reconciliation for payment {}",
                    candidate.getId(),
                    exception
            );
        }
    }
}
