
package com.commercescale.payment.service;

import com.commercescale.payment.dto.PaymentResponse;
import com.commercescale.payment.entity.Payment;
import com.commercescale.payment.provider.PaymentProvider;
import com.commercescale.payment.provider.PaymentProvider.PaymentResult;
import com.commercescale.payment.repository.PaymentRepository;

import jakarta.persistence.EntityNotFoundException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class PaymentService {

    private static final Logger log =
            LoggerFactory.getLogger(PaymentService.class);

    private final PaymentAttemptService paymentAttemptService;
    private final PaymentFinalizationService paymentFinalizationService;
    private final PaymentProvider paymentProvider;
    private final PaymentRepository paymentRepository;

    public PaymentService(
            PaymentAttemptService paymentAttemptService,
            PaymentFinalizationService paymentFinalizationService,
            PaymentProvider paymentProvider,
            PaymentRepository paymentRepository
    ) {
        this.paymentAttemptService = paymentAttemptService;
        this.paymentFinalizationService = paymentFinalizationService;
        this.paymentProvider = paymentProvider;
        this.paymentRepository = paymentRepository;
    }

    /*
     * Intentionally not @Transactional.
     *
     * The attempt and finalization services own separate transactions.
     * The provider call must happen between those transactions.
     */
    public PaymentResponse processPayment(
            Long orderId,
            Long userId,
            String idempotencyKey
    ) {

        if (idempotencyKey != null) {
            idempotencyKey = idempotencyKey.trim();
        }

        PaymentAttemptService.PaymentAttempt attempt =
                paymentAttemptService.initiatePayment(
                        orderId,
                        userId,
                        idempotencyKey
                );

        // Existing attempts are returned without another provider call.
        if (!attempt.shouldCallProvider()) {
            return attempt.response();
        }

        PaymentResult providerResult;

        try {
            // External call occurs outside a database transaction.
            providerResult = paymentProvider.processPayment(
                    attempt.idempotencyKey()
            );
        } catch (RuntimeException exception) {

            log.warn(
                    "Payment provider call failed for payment {}. "
                            + "Payment remains pending for reconciliation.",
                    attempt.paymentId(),
                    exception
            );

            return findPaymentResponse(attempt.paymentId());
        }

        // An absent or incomplete response is not proof of a decline.
        if (providerResult == null
                || providerResult.outcome() == null
                || providerResult.outcome() == PaymentResult.Outcome.UNKNOWN) {

            log.warn(
                    "Payment provider returned an unknown result for payment {}",
                    attempt.paymentId()
            );

            return findPaymentResponse(attempt.paymentId());
        }

        // An approval without a reference is also ambiguous.
        if (providerResult.outcome() == PaymentResult.Outcome.APPROVED
                && (providerResult.providerReference() == null
                || providerResult.providerReference().isBlank())) {

            log.warn(
                    "Payment provider approved payment {} without a reference. "
                            + "Payment remains pending.",
                    attempt.paymentId()
            );

            return findPaymentResponse(attempt.paymentId());
        }

        try {
            return paymentFinalizationService.finalizePayment(
                    attempt.paymentId(),
                    providerResult
            );
        } catch (RuntimeException exception) {

            log.error(
                    "Could not finalize payment {}. "
                            + "Payment remains pending if finalization rolled back.",
                    attempt.paymentId(),
                    exception
            );

            return findPaymentResponse(attempt.paymentId());
        }
    }

    private PaymentResponse findPaymentResponse(Long paymentId) {

        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() ->
                        new EntityNotFoundException("Payment not found")
                );

        return new PaymentResponse(
                payment.getId(),
                payment.getOrder().getId(),
                payment.getAmount(),
                payment.getStatus(),
                payment.getProviderReference(),
                payment.getFailureReason(),
                payment.getCreatedAt(),
                payment.getUpdatedAt()
        );
    }
}
