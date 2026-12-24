package com.commercescale.payment.service;

import com.commercescale.payment.provider.PaymentProvider;
import com.commercescale.payment.provider.PaymentProvider.PaymentResult;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
            PaymentReconciliationRetryService retryService
    ) {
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
                "Starting payment reconciliation. Batch size: {}",
                batchSize
        );

        while (processed < batchSize) {
            Optional<ClaimedPayment> nextClaim =
                    claimService.claimNextDuePayment();

            if (nextClaim.isEmpty()) {
                break;
            }

            ClaimedPayment claimed = nextClaim.get();
            processed++;

            try {
                PaymentResult result =
                        paymentProvider.lookupPayment(
                                claimed.idempotencyKey()
                        );

                if (result == null
                        || result.outcome() == null
                        || result.outcome()
                        == PaymentResult.Outcome.UNKNOWN) {

                    scheduleRetry(claimed);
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
                        "Payment reconciliation failed for payment ID {}",
                        claimed.paymentId(),
                        exception
                );

                scheduleRetry(claimed);
            }
        }

        log.info(
                "Payment reconciliation completed. Processed: {}, "
                        + "Finalized: {}, Unresolved: {}, Errors: {}",
                processed,
                finalized,
                unresolved,
                errors
        );
    }

    private void scheduleRetry(ClaimedPayment claimed) {
        try {
            boolean scheduled = retryService.scheduleRetry(
                    claimed.paymentId(),
                    claimed.claimToken()
            );

            if (scheduled) {
                log.info(
                        "Scheduled reconciliation retry for payment ID {}",
                        claimed.paymentId()
                );
            } else {
                log.warn(
                        "Could not schedule retry because claim is no longer "
                                + "valid for payment ID {}",
                        claimed.paymentId()
                );
            }

        } catch (Exception exception) {
            log.error(
                    "Failed to schedule reconciliation retry for payment ID {}",
                    claimed.paymentId(),
                    exception
            );
        }
    }
}
