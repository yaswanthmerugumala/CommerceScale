
package com.commercescale.payment.service;

import com.commercescale.payment.entity.PaymentStatus;
import com.commercescale.payment.repository.PaymentRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class PaymentReconciliationRetryService {

    private final PaymentRepository paymentRepository;

    public PaymentReconciliationRetryService(
            PaymentRepository paymentRepository
    ) {
        this.paymentRepository = paymentRepository;
    }

    @Transactional
    public void scheduleRetry(
            Long paymentId,
            Instant nextAttemptAt
    ) {

        paymentRepository.findByIdForUpdate(paymentId)
                .ifPresent(payment -> {
                    if (payment.getStatus() == PaymentStatus.PENDING) {
                        payment.scheduleNextReconciliation(nextAttemptAt);
                    }
                });
    }
}
