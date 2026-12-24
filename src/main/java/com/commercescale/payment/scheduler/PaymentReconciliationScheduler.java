package com.commercescale.payment.scheduler;

import com.commercescale.payment.service.PaymentReconciliationService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
        name = "app.payment.reconciliation.enabled",
        havingValue = "true"
)
public class PaymentReconciliationScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(PaymentReconciliationScheduler.class);

    private final PaymentReconciliationService reconciliationService;

    public PaymentReconciliationScheduler(
            PaymentReconciliationService reconciliationService
    ) {
        this.reconciliationService = reconciliationService;
    }

    @Scheduled(
            fixedDelayString =
                    "${app.payment.reconciliation.interval-ms:60000}"
    )
    public void reconcilePayments() {
        try {
            reconciliationService.reconcileStalePayments();
        } catch (Exception exception) {
            log.error(
                    "Scheduled payment reconciliation cycle failed",
                    exception
            );
        }
    }
}