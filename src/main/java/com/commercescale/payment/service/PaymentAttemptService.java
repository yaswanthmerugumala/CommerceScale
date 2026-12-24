
package com.commercescale.payment.service;

import com.commercescale.inventory.service.ReservationService;
import com.commercescale.order.entity.Order;
import com.commercescale.order.entity.OrderItem;
import com.commercescale.order.entity.OrderStatus;
import com.commercescale.order.repository.OrderRepository;
import com.commercescale.payment.dto.PaymentResponse;
import com.commercescale.payment.entity.Payment;
import com.commercescale.payment.repository.PaymentRepository;

import jakarta.persistence.EntityNotFoundException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Service
public class PaymentAttemptService {

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final ReservationService reservationService;
    private final long reconciliationStaleAfterMs;

    public PaymentAttemptService(
            OrderRepository orderRepository,
            PaymentRepository paymentRepository,
            ReservationService reservationService,
            @Value("${app.payment.reconciliation.stale-after-ms:120000}")
            long reconciliationStaleAfterMs
    ) {
        if (reconciliationStaleAfterMs <= 0) {
            throw new IllegalArgumentException(
                    "Reconciliation stale-after duration must be positive"
            );
        }

        this.orderRepository = orderRepository;
        this.paymentRepository = paymentRepository;
        this.reservationService = reservationService;
        this.reconciliationStaleAfterMs = reconciliationStaleAfterMs;
    }

    @Transactional
    public PaymentAttempt initiatePayment(
            Long orderId,
            Long userId,
            String idempotencyKey
    ) {

        validateRequest(orderId, userId, idempotencyKey);
        idempotencyKey = idempotencyKey.trim();

        Order order = orderRepository
                .findByIdAndUserIdForUpdate(orderId, userId)
                .orElseThrow(() ->
                        new EntityNotFoundException("Order not found")
                );

        // An existing idempotency key must never create another attempt.
        var existingByKey =
                paymentRepository.findByIdempotencyKey(idempotencyKey);

        if (existingByKey.isPresent()) {

            Payment existingPayment = existingByKey.get();

            if (!Objects.equals(
                    existingPayment.getOrder().getId(),
                    orderId
            )) {
                throw new IllegalStateException(
                        "Idempotency key has already been used"
                );
            }

            return toAttempt(existingPayment, false);
        }

        // This project allows only one payment record per order.
        var existingByOrder =
                paymentRepository.findByOrderId(orderId);

        if (existingByOrder.isPresent()) {
            throw new IllegalStateException(
                    "A payment has already been initiated for this order"
            );
        }

        if (order.getStatus() != OrderStatus.PENDING_PAYMENT) {
            throw new IllegalStateException(
                    "Only pending-payment orders can be paid"
            );
        }

        if (order.getItems().isEmpty()) {
            throw new IllegalStateException(
                    "An order without items cannot be paid"
            );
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

        // Protect reservations before the payment provider is contacted.
        // If payment creation subsequently fails, this transaction rolls back.
        boolean reservationsProtected =
                reservationService.protectAllForPayment(reservationIds);

        if (!reservationsProtected) {
            throw new IllegalStateException(
                    "One or more reservations have expired or are no longer active"
            );
        }

        Payment payment = new Payment(order, idempotencyKey);

        // Schedule the first reconciliation attempt after the stale period.
        payment.scheduleNextReconciliation(
                Instant.now().plusMillis(reconciliationStaleAfterMs)
        );

        try {
            payment = paymentRepository.saveAndFlush(payment);
        } catch (DataIntegrityViolationException exception) {
            throw new IllegalStateException(
                    "A payment already exists for this order or idempotency key",
                    exception
            );
        }

        return toAttempt(payment, true);
    }

    private PaymentAttempt toAttempt(
            Payment payment,
            boolean shouldCallProvider
    ) {

        PaymentResponse response = new PaymentResponse(
                payment.getId(),
                payment.getOrder().getId(),
                payment.getAmount(),
                payment.getStatus(),
                payment.getProviderReference(),
                payment.getFailureReason(),
                payment.getCreatedAt(),
                payment.getUpdatedAt()
        );

        return new PaymentAttempt(
                payment.getId(),
                payment.getOrder().getId(),
                payment.getOrder().getUser().getId(),
                payment.getIdempotencyKey(),
                shouldCallProvider,
                response
        );
    }

    private void validateRequest(
            Long orderId,
            Long userId,
            String idempotencyKey
    ) {

        if (orderId == null || orderId <= 0) {
            throw new IllegalArgumentException(
                    "Valid order ID is required"
            );
        }

        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException(
                    "Valid user ID is required"
            );
        }

        if (idempotencyKey == null
                || idempotencyKey.isBlank()
                || idempotencyKey.trim().length() > 100) {

            throw new IllegalArgumentException(
                    "A valid idempotency key is required"
            );
        }
    }

    public record PaymentAttempt(
            Long paymentId,
            Long orderId,
            Long userId,
            String idempotencyKey,
            boolean shouldCallProvider,
            PaymentResponse response
    ) {
    }
}
