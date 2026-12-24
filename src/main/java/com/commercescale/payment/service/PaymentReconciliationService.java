
package com.commercescale.payment.service;

import com.commercescale.payment.provider.PaymentProvider;
import com.commercescale.payment.provider.PaymentProvider.PaymentResult;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class PaymentReconciliationService {

    private static final Logger log =
            LoggerFactory.getLogger(PaymentReconciliationService.class);

    private final PaymentReconciliationClaimService claimService;
    private final PaymentProvider paymentProvider;
    private final PaymentFinalizationService finalizationService;
    private final PaymentReconciliationRetryService retryService;

    public PaymentReconciliationService(
            PaymentReconciliationClaimService claimService,
            PaymentProvider paymentProvider,
            PaymentFinalizationService finalizationService,
            PaymentReconciliationRetryService retryService,
            @Value("${app.payment.reconciliation.stale-after-ms:120000}")
            long staleAfterMs,
            @Value("${app.payment.reconciliation.retry-delay-ms:120000}")
            long retryDelayMs
    ) {
        if (staleAfterMs <= 0 || retryDelayMs <= 0) {
            throw new IllegalArgumentException(
                    "Reconciliation thresholds must be positive"
            );
        }

        this.claimService = claimService;
        this.paymentProvider = paymentProvider;
        this.finalizationService = finalizationService;
        this.retryService = retryService;
    }

    public void reconcileStalePayments() {

        int finalized = 0;
        int unresolved = 0;
        int errors = 0;
        int processed = 0;

        int batchSize = claimService.getBatchSize();

        log.info(
                "Starting payment reconciliation. Maximum batch size: {}",
                batchSize
        );

        while (processed < batchSize) {

            // Each claim is committed before the provider lookup.
            Optional<ClaimedPayment> nextClaim =
                    claimService.claimNextDuePayment();

            if (nextClaim.isEmpty()) {
                break;
            }

            ClaimedPayment claimed = nextClaim.get();
            processed++;

            try {
                PaymentResult result = paymentProvider.lookupPayment(
                        claimed.idempotencyKey()
                );

                if (result == null
                        || result.outcome() == null
                        || result.outcome()
                        == PaymentResult.Outcome.UNKNOWN) {

                    scheduleRetry(
                            claimed,
                            "Provider status is unknown"
                    );

                    unresolved++;
                    continue;
                }

                finalizationService.finalizePayment(
                        claimed.paymentId(),
                        claimed.claimToken(),
                        result
                );

                finalized++;

            } catch (Exception exception) {

                errors++;

                log.error(
                        "Payment reconciliation failed for payment {}",
                        claimed.paymentId(),
                        exception
                );

                scheduleRetry(
                        claimed,
                        "Provider lookup or finalization failed"
                );
            }
        }

        log.info(
                "Payment reconciliation completed. Processed: {}, finalized: {}, unresolved: {}, errors: {}",
                processed,
                finalized,
                unresolved,
                errors
        );
    }

    private void scheduleRetry(
            ClaimedPayment claimed,
            String reason
    ) {
        try {
            boolean scheduled = retryService.scheduleRetry(
                    claimed.paymentId(),
                    claimed.claimToken()
            );

            if (scheduled) {
                log.info(
                        "Scheduled next reconciliation for payment {}. Reason: {}",
                        claimed.paymentId(),
                        reason
                );
            } else {
                log.warn(
                        "Could not schedule retry for payment {} because its claim is no longer valid",
                        claimed.paymentId()
                );
            }

        } catch (Exception exception) {
            log.error(
                    "Failed to schedule next reconciliation for payment {}",
                    claimed.paymentId(),
                    exception
            );
        }
    }
}
