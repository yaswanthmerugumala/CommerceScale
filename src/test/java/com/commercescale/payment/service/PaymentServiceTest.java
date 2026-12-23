
package com.commercescale.payment.service;

import com.commercescale.order.entity.Order;
import com.commercescale.payment.dto.PaymentResponse;
import com.commercescale.payment.entity.Payment;
import com.commercescale.payment.entity.PaymentStatus;
import com.commercescale.payment.provider.PaymentProvider;
import com.commercescale.payment.provider.PaymentProvider.PaymentResult;
import com.commercescale.payment.repository.PaymentRepository;

import jakarta.persistence.EntityNotFoundException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @Mock
    private PaymentAttemptService paymentAttemptService;

    @Mock
    private PaymentFinalizationService paymentFinalizationService;

    @Mock
    private PaymentProvider paymentProvider;

    @Mock
    private PaymentRepository paymentRepository;

    private PaymentService paymentService;

    private final String idempotencyKey = "payment-key-1";

    private PaymentResponse pendingResponse;

    private PaymentAttemptService.PaymentAttempt attempt;

    @BeforeEach
    void setUp() {

        paymentService = new PaymentService(
                paymentAttemptService,
                paymentFinalizationService,
                paymentProvider,
                paymentRepository
        );

        Instant now = Instant.now();

        pendingResponse = new PaymentResponse(
                100L,
                10L,
                new BigDecimal("100.00"),
                PaymentStatus.PENDING,
                null,
                null,
                now,
                now
        );

        attempt = new PaymentAttemptService.PaymentAttempt(
                100L,
                10L,
                1L,
                idempotencyKey,
                true,
                pendingResponse
        );

        when(paymentAttemptService.initiatePayment(
                10L, 1L, idempotencyKey
        )).thenReturn(attempt);
    }

    private Payment createPendingPayment() {

        Payment payment = mock(Payment.class);
        Order order = mock(Order.class);

        when(payment.getId()).thenReturn(100L);
        when(payment.getOrder()).thenReturn(order);
        when(order.getId()).thenReturn(10L);
        when(payment.getAmount()).thenReturn(new BigDecimal("100.00"));
        when(payment.getStatus()).thenReturn(PaymentStatus.PENDING);
        when(payment.getProviderReference()).thenReturn(null);
        when(payment.getFailureReason()).thenReturn(null);
        when(payment.getCreatedAt()).thenReturn(pendingResponse.createdAt());
        when(payment.getUpdatedAt()).thenReturn(pendingResponse.updatedAt());

        return payment;
    }

    @Test
    void processPaymentShouldFinalizeApprovedPayment() {

        PaymentResult providerResult = new PaymentResult(
                PaymentResult.Outcome.APPROVED,
                "SIM-12345",
                null
        );

        PaymentResponse successResponse = new PaymentResponse(
                100L, 10L, new BigDecimal("100.00"),
                PaymentStatus.SUCCESS, "SIM-12345", null,
                pendingResponse.createdAt(), Instant.now()
        );

        when(paymentProvider.processPayment(idempotencyKey))
                .thenReturn(providerResult);

        when(paymentFinalizationService.finalizePayment(100L, providerResult))
                .thenReturn(successResponse);

        PaymentResponse response = paymentService.processPayment(
                10L, 1L, idempotencyKey
        );

        assertEquals(PaymentStatus.SUCCESS, response.status());
        assertEquals("SIM-12345", response.providerReference());
        assertNull(response.failureReason());

        verify(paymentAttemptService).initiatePayment(
                10L, 1L, idempotencyKey
        );
        verify(paymentProvider).processPayment(idempotencyKey);
        verify(paymentFinalizationService).finalizePayment(
                100L, providerResult
        );
        verifyNoInteractions(paymentRepository);
    }

    @Test
    void processPaymentShouldFinalizeDeclinedPayment() {

        PaymentResult providerResult = new PaymentResult(
                PaymentResult.Outcome.DECLINED,
                null,
                "Insufficient funds"
        );

        PaymentResponse failedResponse = new PaymentResponse(
                100L, 10L, new BigDecimal("100.00"),
                PaymentStatus.FAILED, null, "Insufficient funds",
                pendingResponse.createdAt(), Instant.now()
        );

        when(paymentProvider.processPayment(idempotencyKey))
                .thenReturn(providerResult);

        when(paymentFinalizationService.finalizePayment(100L, providerResult))
                .thenReturn(failedResponse);

        PaymentResponse response = paymentService.processPayment(
                10L, 1L, idempotencyKey
        );

        assertEquals(PaymentStatus.FAILED, response.status());
        assertEquals("Insufficient funds", response.failureReason());

        verify(paymentFinalizationService).finalizePayment(
                100L, providerResult
        );
    }

    @Test
    void processPaymentShouldKeepPaymentPendingWhenProviderReturnsUnknown() {

        PaymentResult providerResult = new PaymentResult(
                PaymentResult.Outcome.UNKNOWN, null, null
        );

        when(paymentProvider.processPayment(idempotencyKey))
                .thenReturn(providerResult);

        Payment pendingPayment = createPendingPayment();

        when(paymentRepository.findById(100L))
                .thenReturn(Optional.of(pendingPayment));

        PaymentResponse response = paymentService.processPayment(
                10L, 1L, idempotencyKey
        );

        assertEquals(PaymentStatus.PENDING, response.status());
        assertNull(response.providerReference());

        verify(paymentProvider).processPayment(idempotencyKey);
        verify(paymentFinalizationService, never())
                .finalizePayment(any(), any());
    }

    @Test
    void processPaymentShouldKeepPaymentPendingWhenProviderThrowsException() {

        when(paymentProvider.processPayment(idempotencyKey))
                .thenThrow(new RuntimeException("Provider unavailable"));

        Payment pendingPayment = createPendingPayment();

        when(paymentRepository.findById(100L))
                .thenReturn(Optional.of(pendingPayment));

        PaymentResponse response = paymentService.processPayment(
                10L, 1L, idempotencyKey
        );

        assertEquals(PaymentStatus.PENDING, response.status());
        assertNull(response.providerReference());

        verify(paymentProvider).processPayment(idempotencyKey);
        verify(paymentFinalizationService, never())
                .finalizePayment(any(), any());
    }

    @Test
    void processPaymentShouldReturnPendingWhenFinalizationFails() {

        PaymentResult providerResult = new PaymentResult(
                PaymentResult.Outcome.APPROVED,
                "SIM-12345",
                null
        );

        when(paymentProvider.processPayment(idempotencyKey))
                .thenReturn(providerResult);

        when(paymentFinalizationService.finalizePayment(100L, providerResult))
                .thenThrow(new RuntimeException("Outbox insert failed"));

        Payment pendingPayment = createPendingPayment();

        when(paymentRepository.findById(100L))
                .thenReturn(Optional.of(pendingPayment));

        PaymentResponse response = paymentService.processPayment(
                10L, 1L, idempotencyKey
        );

        assertEquals(PaymentStatus.PENDING, response.status());
        assertNull(response.providerReference());

        verify(paymentFinalizationService).finalizePayment(
                100L, providerResult
        );
    }

    @Test
    void processPaymentShouldNotCallProviderForExistingPendingAttempt() {

        PaymentAttemptService.PaymentAttempt existingAttempt =
                new PaymentAttemptService.PaymentAttempt(
                        100L, 10L, 1L, idempotencyKey, false, pendingResponse
                );

        when(paymentAttemptService.initiatePayment(
                10L, 1L, idempotencyKey
        )).thenReturn(existingAttempt);

        PaymentResponse response = paymentService.processPayment(
                10L, 1L, idempotencyKey
        );

        assertEquals(PaymentStatus.PENDING, response.status());

        verifyNoInteractions(paymentProvider);
        verifyNoInteractions(paymentFinalizationService);
        verifyNoInteractions(paymentRepository);
    }

    @Test
    void processPaymentShouldRejectOrderNotOwnedByUser() {

        when(paymentAttemptService.initiatePayment(
                10L, 1L, idempotencyKey
        )).thenThrow(
                new EntityNotFoundException("Order not found")
        );

        assertThrows(
                EntityNotFoundException.class,
                () -> paymentService.processPayment(
                        10L, 1L, idempotencyKey
                )
        );

        verifyNoInteractions(paymentProvider);
        verifyNoInteractions(paymentFinalizationService);
        verifyNoInteractions(paymentRepository);
    }
}
