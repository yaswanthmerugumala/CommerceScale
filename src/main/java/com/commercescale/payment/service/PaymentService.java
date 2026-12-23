
package com.commercescale.payment.service;

import com.commercescale.inventory.service.ReservationService;
import com.commercescale.order.entity.Order;
import com.commercescale.order.entity.OrderItem;
import com.commercescale.order.entity.OrderStatus;
import com.commercescale.order.repository.OrderRepository;
import com.commercescale.outbox.service.OutboxEventService;
import com.commercescale.payment.dto.PaymentResponse;
import com.commercescale.payment.entity.Payment;
import com.commercescale.payment.repository.PaymentRepository;
import com.commercescale.payment.provider.PaymentProvider;
import com.commercescale.payment.provider.PaymentProvider.PaymentResult;

import jakarta.persistence.EntityNotFoundException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Objects;

@Service
public class PaymentService {

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final ReservationService reservationService;
    private final PaymentProvider paymentProvider;
    private final OutboxEventService outboxEventService;
    private final ObjectMapper objectMapper;
    private final boolean simulateFailure;

    public PaymentService(
            OrderRepository orderRepository,
            PaymentRepository paymentRepository,
            ReservationService reservationService,
            PaymentProvider paymentProvider,
            OutboxEventService outboxEventService,
            ObjectMapper objectMapper,
            @Value("${app.payment.simulate-failure:false}")
            boolean simulateFailure
    ) {
        this.orderRepository = orderRepository;
        this.paymentRepository = paymentRepository;
        this.reservationService = reservationService;
        this.paymentProvider = paymentProvider;
        this.outboxEventService = outboxEventService;
        this.objectMapper = objectMapper;
        this.simulateFailure = simulateFailure;
    }

    @Transactional
    public PaymentResponse processPayment(
            Long orderId,
            Long userId,
            String idempotencyKey
    ) {

        // Normalize idempotency key.
        if (idempotencyKey != null) {
            idempotencyKey = idempotencyKey.trim();
        }

        validateRequest(orderId, userId, idempotencyKey);

        // Lock order to prevent concurrent payment processing.
        Order order = orderRepository
                .findByIdAndUserIdForUpdate(orderId, userId)
                .orElseThrow(() ->
                        new EntityNotFoundException("Order not found")
                );

        // Check existing payment by idempotency key.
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

            return toResponse(existingPayment);
        }

        // Prevent duplicate payments for the same order.
        var existingByOrder =
                paymentRepository.findByOrderId(orderId);

        if (existingByOrder.isPresent()) {
            throw new IllegalStateException(
                    "A payment has already been initiated for this order"
            );
        }

        // Validate order status.
        if (order.getStatus() != OrderStatus.PENDING_PAYMENT) {
            throw new IllegalStateException(
                    "Only pending-payment orders can be paid"
            );
        }

        if (order.getItems() == null || order.getItems().isEmpty()) {
            throw new IllegalStateException(
                    "An order without items cannot be paid"
            );
        }

        // Validate inventory reservations.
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

        // Create payment record.
        Payment payment = new Payment(order, idempotencyKey);

        try {
            payment = paymentRepository.saveAndFlush(payment);
        } catch (DataIntegrityViolationException exception) {
            throw new IllegalStateException(
                    "A payment already exists for this order or idempotency key",
                    exception
            );
        }

        // Process simulated payment.
        PaymentResult providerResult =
                simulateFailure
                        ? paymentProvider.processFailedPayment(
                        "Simulated payment failure"
                )
                        : paymentProvider.processPayment();

        if (providerResult == null) {
            throw new IllegalStateException(
                    "Payment provider returned an invalid response"
            );
        }

        // Handle declined payment.
        if (!providerResult.successful()) {

            reservationService.releaseAll(reservationIds);

            order.cancel();

            String failureReason =
                    providerResult.failureReason() == null
                            || providerResult.failureReason().isBlank()
                            ? "Payment was declined by the provider"
                            : providerResult.failureReason();

            payment.markFailed(failureReason);

            paymentRepository.saveAndFlush(payment);

            recordPaymentEvent(payment, "PAYMENT_FAILED");

            return toResponse(payment);
        }

        // Validate successful provider response.
        if (providerResult.providerReference() == null
                || providerResult.providerReference().isBlank()) {

            throw new IllegalStateException(
                    "Successful payment response has no provider reference"
            );
        }

        // Fulfill inventory reservations.
        boolean reservationsFulfilled =
                reservationService.fulfillAll(reservationIds);

        if (!reservationsFulfilled) {

            String failureReason =
                    "One or more inventory reservations expired or became invalid";

            // Inventory cannot be fulfilled, so cancel the order.
            order.cancel();

            // Match the current test's expected behavior.
            payment.markFailed(failureReason);

            paymentRepository.saveAndFlush(payment);

            // Record the failure in the transactional outbox.
            recordPaymentEvent(payment, "PAYMENT_FAILED");

            return toResponse(payment);
        }

        // Confirm order.
        order.confirm();

        // Mark payment successful.
        payment.markSuccessful(
                providerResult.providerReference()
        );

        paymentRepository.saveAndFlush(payment);

        // Record transactional outbox event.
        recordPaymentEvent(payment, "PAYMENT_SUCCEEDED");

        return toResponse(payment);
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
                || idempotencyKey.length() > 100) {

            throw new IllegalArgumentException(
                    "A valid idempotency key is required"
            );
        }
    }

    private void recordPaymentEvent(
            Payment payment,
            String eventType
    ) {

        ObjectNode payload = objectMapper.createObjectNode();

        payload.put("paymentId", payment.getId());
        payload.put("orderId", payment.getOrder().getId());

        payload.put(
                "userId",
                payment.getOrder().getUser().getId()
        );

        payload.put(
                "email",
                payment.getOrder().getUser().getEmail()
        );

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
