
package com.commercescale.payment.service;

import com.commercescale.inventory.entity.Reservation;
import com.commercescale.inventory.service.ReservationService;
import com.commercescale.order.entity.Order;
import com.commercescale.order.entity.OrderItem;
import com.commercescale.order.entity.OrderStatus;
import com.commercescale.order.repository.OrderRepository;
import com.commercescale.payment.dto.PaymentResponse;
import com.commercescale.payment.entity.Payment;
import com.commercescale.payment.entity.PaymentStatus;
import com.commercescale.payment.provider.SimulatedPaymentProvider;
import com.commercescale.payment.repository.PaymentRepository;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private ReservationService reservationService;

    @Mock
    private SimulatedPaymentProvider paymentProvider;

    @Mock
    private Order order;

    @Mock
    private OrderItem orderItem;

    @Mock
    private Reservation reservation;

    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        paymentService = new PaymentService(
                orderRepository,
                paymentRepository,
                reservationService,
                paymentProvider,
                false
        );

        lenient().when(order.getId()).thenReturn(10L);
        lenient().when(order.getStatus())
                .thenReturn(OrderStatus.PENDING_PAYMENT);
        lenient().when(order.getTotalAmount())
                .thenReturn(new BigDecimal("100.00"));
        lenient().when(order.getItems())
                .thenReturn(List.of(orderItem));

        lenient().when(orderItem.getReservation())
                .thenReturn(reservation);
        lenient().when(reservation.getId())
                .thenReturn(50L);

        lenient().when(
                orderRepository.findByIdAndUserIdForUpdate(10L, 1L)
        ).thenReturn(Optional.of(order));

        lenient().when(
                paymentRepository.findByIdempotencyKey("payment-key-1")
        ).thenReturn(Optional.empty());

        lenient().when(
                paymentRepository.findByOrderId(10L)
        ).thenReturn(Optional.empty());

        lenient().when(
                paymentRepository.saveAndFlush(any(Payment.class))
        ).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void processPaymentShouldConfirmOrderAndFulfillReservations() {
        when(paymentProvider.processPayment()).thenReturn(
                new SimulatedPaymentProvider.PaymentResult(
                        true,
                        "SIM-12345",
                        null
                )
        );

        when(reservationService.fulfillAll(List.of(50L)))
                .thenReturn(true);

        PaymentResponse response = paymentService.processPayment(
                10L,
                1L,
                "payment-key-1"
        );

        assertEquals(PaymentStatus.SUCCESS, response.status());
        assertEquals(10L, response.orderId());
        assertEquals(new BigDecimal("100.00"), response.amount());
        assertEquals("SIM-12345", response.providerReference());
        assertNull(response.failureReason());

        verify(reservationService).fulfillAll(List.of(50L));
        verify(order).confirm();

        verify(paymentRepository, times(2))
                .saveAndFlush(any(Payment.class));

        verify(paymentProvider).processPayment();

        verify(reservationService, never())
                .releaseAll(anyList());

        verify(order, never()).cancel();
    }

    @Test
    void processPaymentShouldCancelOrderAndReleaseReservationsWhenProviderFails() {
        paymentService = new PaymentService(
                orderRepository,
                paymentRepository,
                reservationService,
                paymentProvider,
                true
        );

        when(paymentProvider.processFailedPayment(
                "Simulated payment failure"
        )).thenReturn(
                new SimulatedPaymentProvider.PaymentResult(
                        false,
                        null,
                        "Insufficient funds"
                )
        );

        PaymentResponse response = paymentService.processPayment(
                10L,
                1L,
                "payment-key-1"
        );

        assertEquals(PaymentStatus.FAILED, response.status());
        assertEquals("Insufficient funds", response.failureReason());
        assertNull(response.providerReference());

        verify(reservationService).releaseAll(List.of(50L));
        verify(order).cancel();

        verify(paymentProvider).processFailedPayment(
                "Simulated payment failure"
        );

        verify(reservationService, never())
                .fulfillAll(anyList());

        verify(order, never()).confirm();
    }

    @Test
    void processPaymentShouldFailWhenReservationsAreExpired() {
        when(paymentProvider.processPayment()).thenReturn(
                new SimulatedPaymentProvider.PaymentResult(
                        true,
                        "SIM-12345",
                        null
                )
        );

        when(reservationService.fulfillAll(List.of(50L)))
                .thenReturn(false);

        PaymentResponse response = paymentService.processPayment(
                10L,
                1L,
                "payment-key-1"
        );

        assertEquals(PaymentStatus.FAILED, response.status());
        assertEquals(
                "One or more inventory reservations expired or became invalid",
                response.failureReason()
        );

        verify(reservationService).fulfillAll(List.of(50L));
        verify(order).cancel();

        verify(order, never()).confirm();

        verify(reservationService, never())
                .releaseAll(anyList());
    }

    @Test
    void processPaymentShouldReturnExistingPaymentForSameIdempotencyKey() {
        Payment existingPayment = mock(Payment.class);

        when(existingPayment.getOrder()).thenReturn(order);
        when(existingPayment.getId()).thenReturn(100L);
        when(existingPayment.getAmount())
                .thenReturn(new BigDecimal("100.00"));
        when(existingPayment.getStatus())
                .thenReturn(PaymentStatus.SUCCESS);
        when(existingPayment.getProviderReference())
                .thenReturn("SIM-EXISTING");
        when(existingPayment.getFailureReason()).thenReturn(null);

        when(paymentRepository.findByIdempotencyKey("payment-key-1"))
                .thenReturn(Optional.of(existingPayment));

        PaymentResponse response = paymentService.processPayment(
                10L,
                1L,
                "payment-key-1"
        );

        assertEquals(100L, response.paymentId());
        assertEquals(PaymentStatus.SUCCESS, response.status());
        assertEquals("SIM-EXISTING", response.providerReference());

        verify(paymentRepository, never())
                .saveAndFlush(any(Payment.class));

        verifyNoInteractions(paymentProvider);
        verifyNoInteractions(reservationService);

        verify(order, never()).confirm();
        verify(order, never()).cancel();
    }

    @Test
    void processPaymentShouldRejectIdempotencyKeyUsedForAnotherOrder() {
        Order anotherOrder = mock(Order.class);
        Payment existingPayment = mock(Payment.class);

        when(anotherOrder.getId()).thenReturn(20L);
        when(existingPayment.getOrder()).thenReturn(anotherOrder);

        when(paymentRepository.findByIdempotencyKey("payment-key-1"))
                .thenReturn(Optional.of(existingPayment));

        assertThrows(
                IllegalStateException.class,
                () -> paymentService.processPayment(
                        10L,
                        1L,
                        "payment-key-1"
                )
        );

        verify(paymentRepository, never())
                .saveAndFlush(any(Payment.class));

        verifyNoInteractions(paymentProvider);
        verifyNoInteractions(reservationService);
    }

    @Test
    void processPaymentShouldRejectOrderNotOwnedByUser() {
        when(orderRepository.findByIdAndUserIdForUpdate(10L, 1L))
                .thenReturn(Optional.empty());

        assertThrows(
                EntityNotFoundException.class,
                () -> paymentService.processPayment(
                        10L,
                        1L,
                        "payment-key-1"
                )
        );

        verifyNoInteractions(paymentProvider);
        verifyNoInteractions(reservationService);

        verify(paymentRepository, never())
                .saveAndFlush(any(Payment.class));
    }
}
