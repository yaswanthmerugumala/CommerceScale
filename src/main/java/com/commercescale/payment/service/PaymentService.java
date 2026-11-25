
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
import com.commercescale.payment.provider.SimulatedPaymentProvider;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

@Service
public class PaymentService {

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final ReservationService reservationService;
    private final SimulatedPaymentProvider paymentProvider;
    private final OutboxEventService outboxEventService;
    private final ObjectMapper objectMapper;
    private final boolean simulateFailure;

    public PaymentService(
            OrderRepository orderRepository,
            PaymentRepository paymentRepository,
            ReservationService reservationService,
            SimulatedPaymentProvider paymentProvider,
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

        Order order = orderRepository
                .findByIdAndUserIdForUpdate(orderId, userId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Order not found"
                ));

        var existingByKey = paymentRepository
                .findByIdempotencyKey(idempotencyKey);

        if (existingByKey.isPresent()) {
            Payment existingPayment = existingByKey.get();

            if (!existingPayment.getOrder().getId().equals(orderId)) {
                throw new IllegalStateException(
                        "Idempotency key has already been used"
                );
            }

            return toResponse(existingPayment);
        }

        var existingByOrder = paymentRepository.findByOrderId(orderId);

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
                .map(reservation -> reservation.getId())
                .toList();

        Payment payment = new Payment(order, idempotencyKey);
        payment = paymentRepository.saveAndFlush(payment);

        SimulatedPaymentProvider.PaymentResult providerResult =
                simulateFailure
                        ? paymentProvider.processFailedPayment(
                        "Simulated payment failure"
                )
                        : paymentProvider.processPayment();

        if (!providerResult.successful()) {
            reservationService.releaseAll(reservationIds);

            order.cancel();

            payment.markFailed(
                    providerResult.failureReason() == null
                            || providerResult.failureReason().isBlank()
                            ? "Payment was declined by the simulated provider"
                            : providerResult.failureReason()
            );

            paymentRepository.saveAndFlush(payment);

            recordPaymentEvent(payment, "PAYMENT_FAILED");

            return toResponse(payment);
        }

        boolean reservationsFulfilled =
                reservationService.fulfillAll(reservationIds);

        if (!reservationsFulfilled) {
            payment.markFailed(
                    "One or more inventory reservations expired or became invalid"
            );

            order.cancel();

            paymentRepository.saveAndFlush(payment);

            recordPaymentEvent(payment, "PAYMENT_FAILED");

            return toResponse(payment);
        }

        order.confirm();

        payment.markSuccessful(providerResult.providerReference());

        paymentRepository.saveAndFlush(payment);

        recordPaymentEvent(payment, "PAYMENT_SUCCEEDED");

        return toResponse(payment);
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
