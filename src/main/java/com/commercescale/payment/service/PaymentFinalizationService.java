
package com.commercescale.payment.service;

import com.commercescale.inventory.service.ReservationService;
import com.commercescale.order.entity.Order;
import com.commercescale.order.entity.OrderItem;
import com.commercescale.order.repository.OrderRepository;
import com.commercescale.outbox.service.OutboxEventService;
import com.commercescale.payment.dto.PaymentResponse;
import com.commercescale.payment.entity.Payment;
import com.commercescale.payment.entity.PaymentStatus;
import com.commercescale.payment.provider.PaymentProvider.PaymentResult;
import com.commercescale.payment.repository.PaymentRepository;

import jakarta.persistence.EntityNotFoundException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Objects;

@Service
public class PaymentFinalizationService {

    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final ReservationService reservationService;
    private final OutboxEventService outboxEventService;
    private final ObjectMapper objectMapper;

    public PaymentFinalizationService(
            PaymentRepository paymentRepository,
            OrderRepository orderRepository,
            ReservationService reservationService,
            OutboxEventService outboxEventService,
            ObjectMapper objectMapper
    ) {
        this.paymentRepository = paymentRepository;
        this.orderRepository = orderRepository;
        this.reservationService = reservationService;
        this.outboxEventService = outboxEventService;
        this.objectMapper = objectMapper;
    }

    /**
     * Existing entry point for normal payment processing.
     * This method does not require a reconciliation claim.
     */
    @Transactional
    public PaymentResponse finalizePayment(
            Long paymentId,
            PaymentResult providerResult
    ) {
        return finalizePaymentInternal(
                paymentId,
                null,
                providerResult
        );
    }

    /**
     * Entry point for reconciliation workers.
     * The worker must still own an unexpired claim.
     */
    @Transactional
    public PaymentResponse finalizePayment(
            Long paymentId,
            String claimToken,
            PaymentResult providerResult
    ) {
        if (claimToken == null || claimToken.isBlank()) {
            throw new IllegalArgumentException(
                    "Reconciliation claim token is required"
            );
        }

        return finalizePaymentInternal(
                paymentId,
                claimToken,
                providerResult
        );
    }

    private PaymentResponse finalizePaymentInternal(
            Long paymentId,
            String claimToken,
            PaymentResult providerResult
    ) {
        if (paymentId == null || paymentId <= 0) {
            throw new IllegalArgumentException(
                    "Valid payment ID is required"
            );
        }

        if (providerResult == null || providerResult.outcome() == null) {
            throw new IllegalArgumentException(
                    "Valid provider result is required"
            );
        }

        if (providerResult.outcome() == PaymentResult.Outcome.UNKNOWN) {
            throw new IllegalArgumentException(
                    "Unknown provider results cannot be finalized"
            );
        }

        if (providerResult.outcome() == PaymentResult.Outcome.APPROVED
                && (providerResult.providerReference() == null
                || providerResult.providerReference().isBlank())) {
            throw new IllegalArgumentException(
                    "Approved payment requires a provider reference"
            );
        }

        Payment payment = paymentRepository
                .findByIdForUpdate(paymentId)
                .orElseThrow(() ->
                        new EntityNotFoundException("Payment not found")
                );

        // Another request may already have finalized this payment.
        if (payment.getStatus() != PaymentStatus.PENDING) {
            return toResponse(payment);
        }

        // Validate claim ownership using PostgreSQL's clock.
        if (claimToken != null) {
            assertValidClaim(payment, claimToken);
        }

        Long orderId = payment.getOrder().getId();
        Long userId = payment.getOrder().getUser().getId();

        Order order = orderRepository
                .findByIdAndUserIdForUpdate(orderId, userId)
                .orElseThrow(() ->
                        new EntityNotFoundException("Order not found")
                );

        // Revalidate after waiting for the order lock.
        if (claimToken != null) {
            assertValidClaim(payment, claimToken);
        }

        List<Long> reservationIds = order.getItems()
                .stream()
                .map(OrderItem::getReservation)
                .filter(Objects::nonNull)
                .map(reservation -> reservation.getId())
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        if (reservationIds.size() != order.getItems().size()) {
            throw new IllegalStateException(
                    "One or more order items have invalid reservations"
            );
        }

        if (providerResult.outcome() == PaymentResult.Outcome.DECLINED) {
            finalizeDeclinedPayment(
                    payment,
                    order,
                    reservationIds,
                    providerResult.failureReason()
            );
        } else {
            finalizeApprovedPayment(
                    payment,
                    order,
                    reservationIds,
                    providerResult.providerReference()
            );
        }

        return toResponse(payment);
    }

    private void assertValidClaim(
            Payment payment,
            String claimToken
    ) {
        boolean valid = payment.ownsReconciliationClaim(claimToken)
                && paymentRepository.hasValidReconciliationClaim(
                payment.getId(),
                claimToken
        );

        if (!valid) {
            throw new IllegalStateException(
                    "Reconciliation claim is no longer valid"
            );
        }
    }

    private void finalizeDeclinedPayment(
            Payment payment,
            Order order,
            List<Long> reservationIds,
            String providerFailureReason
    ) {
        reservationService.releasePaymentReservations(reservationIds);

        order.cancel();

        String failureReason =
                providerFailureReason == null
                        || providerFailureReason.isBlank()
                        ? "Payment was declined by the provider"
                        : providerFailureReason;

        payment.markFailed(failureReason);

        paymentRepository.saveAndFlush(payment);

        recordPaymentEvent(payment, "PAYMENT_FAILED");
    }

    private void finalizeApprovedPayment(
            Payment payment,
            Order order,
            List<Long> reservationIds,
            String providerReference
    ) {
        boolean reservationsFulfilled =
                reservationService.fulfillPaymentReservations(
                        reservationIds
                );

        if (!reservationsFulfilled) {
            throw new IllegalStateException(
                    "Payment was approved, but reservations could not be fulfilled"
            );
        }

        order.confirm();

        payment.markSuccessful(providerReference);

        paymentRepository.saveAndFlush(payment);

        recordPaymentEvent(payment, "PAYMENT_SUCCEEDED");
    }

    private void recordPaymentEvent(
            Payment payment,
            String eventType
    ) {
        ObjectNode payload = objectMapper.createObjectNode();

        payload.put("paymentId", payment.getId());
        payload.put("orderId", payment.getOrder().getId());
        payload.put("userId", payment.getOrder().getUser().getId());
        payload.put("email", payment.getOrder().getUser().getEmail());
        payload.put("amount", payment.getAmount());
        payload.put("status", payment.getStatus().name());

        if (payment.getProviderReference() != null) {
            payload.put(
                    "providerReference",
                    payment.getProviderReference()
            );
        }

        if (payment.getFailureReason() != null) {
            payload.put(
                    "failureReason",
                    payment.getFailureReason()
            );
        }

        outboxEventService.recordEvent(
                "PAYMENT",
                payment.getId(),
                eventType,
                payload
        );
    }

    private PaymentResponse toResponse(Payment payment) {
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
