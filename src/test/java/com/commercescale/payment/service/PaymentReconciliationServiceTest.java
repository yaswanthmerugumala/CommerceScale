
package com.commercescale.payment.service;

import com.commercescale.payment.entity.PaymentStatus;
import com.commercescale.payment.provider.PaymentProvider;
import com.commercescale.payment.provider.PaymentProvider.PaymentResult;
import com.commercescale.payment.repository.PaymentReconciliationCandidate;
import com.commercescale.payment.repository.PaymentRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentReconciliationServiceTest {

    private static final int BATCH_SIZE = 50;
    private static final long RETRY_DELAY_MS = 120000L;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private PaymentProvider paymentProvider;

    @Mock
    private PaymentFinalizationService finalizationService;

    @Mock
    private PaymentReconciliationRetryService retryService;

    private PaymentReconciliationService reconciliationService;

    @BeforeEach
    void setUp() {
        reconciliationService = new PaymentReconciliationService(
                paymentRepository,
                paymentProvider,
                finalizationService,
                retryService,
                120000L,
                RETRY_DELAY_MS,
                BATCH_SIZE
        );
    }

    private PaymentReconciliationCandidate candidate(
            Long id,
            String idempotencyKey
    ) {
        PaymentReconciliationCandidate candidate =
                mock(PaymentReconciliationCandidate.class);

        when(candidate.getId()).thenReturn(id);
        when(candidate.getIdempotencyKey()).thenReturn(idempotencyKey);

        return candidate;
    }

    private void givenCandidates(
            PaymentReconciliationCandidate... candidates
    ) {
        when(paymentRepository
                .findByStatusAndNextReconciliationAtBeforeOrderByNextReconciliationAtAsc(
                        eq(PaymentStatus.PENDING),
                        any(Instant.class),
                        eq(PageRequest.of(0, BATCH_SIZE))
                ))
                .thenReturn(List.of(candidates));
    }

    @Test
    void shouldFinalizeApprovedPayment() {

        PaymentReconciliationCandidate candidate =
                candidate(100L, "payment-key-100");

        PaymentResult approved = new PaymentResult(
                PaymentResult.Outcome.APPROVED,
                "SIM-100",
                null
        );

        givenCandidates(candidate);

        when(paymentProvider.lookupPayment("payment-key-100"))
                .thenReturn(approved);

        reconciliationService.reconcileStalePayments();

        verify(paymentProvider).lookupPayment("payment-key-100");

        verify(finalizationService).finalizePayment(100L, approved);

        verifyNoInteractions(retryService);

        verify(paymentProvider, never()).processPayment(anyString());
    }

    @Test
    void shouldFinalizeDeclinedPayment() {

        PaymentReconciliationCandidate candidate =
                candidate(101L, "payment-key-101");

        PaymentResult declined = new PaymentResult(
                PaymentResult.Outcome.DECLINED,
                null,
                "Insufficient funds"
        );

        givenCandidates(candidate);

        when(paymentProvider.lookupPayment("payment-key-101"))
                .thenReturn(declined);

        reconciliationService.reconcileStalePayments();

        verify(finalizationService).finalizePayment(101L, declined);

        verifyNoInteractions(retryService);

        verify(paymentProvider, never()).processPayment(anyString());
    }

    @Test
    void shouldScheduleRetryWhenProviderReturnsUnknown() {

        PaymentReconciliationCandidate candidate =
                candidate(102L, "payment-key-102");

        PaymentResult unknown = new PaymentResult(
                PaymentResult.Outcome.UNKNOWN,
                null,
                null
        );

        givenCandidates(candidate);

        when(paymentProvider.lookupPayment("payment-key-102"))
                .thenReturn(unknown);

        reconciliationService.reconcileStalePayments();

        verify(paymentProvider).lookupPayment("payment-key-102");

        verifyNoInteractions(finalizationService);

        verify(retryService).scheduleRetry(
                eq(102L),
                argThat(nextAttempt ->
                        !nextAttempt.isBefore(
                                Instant.now().plusMillis(RETRY_DELAY_MS - 2000)
                        )
                )
        );

        verify(paymentProvider, never()).processPayment(anyString());
    }

    @Test
    void shouldScheduleRetryWhenProviderLookupFails() {

        PaymentReconciliationCandidate candidate =
                candidate(103L, "payment-key-103");

        givenCandidates(candidate);

        when(paymentProvider.lookupPayment("payment-key-103"))
                .thenThrow(new RuntimeException("Provider unavailable"));

        reconciliationService.reconcileStalePayments();

        verify(retryService).scheduleRetry(
                eq(103L),
                any(Instant.class)
        );

        verifyNoInteractions(finalizationService);

        verify(paymentProvider, never()).processPayment(anyString());
    }

    @Test
    void shouldContinueProcessingWhenOneProviderLookupFails() {

        PaymentReconciliationCandidate first =
                candidate(104L, "payment-key-104");

        PaymentReconciliationCandidate second =
                candidate(105L, "payment-key-105");

        PaymentResult approved = new PaymentResult(
                PaymentResult.Outcome.APPROVED,
                "SIM-105",
                null
        );

        givenCandidates(first, second);

        when(paymentProvider.lookupPayment("payment-key-104"))
                .thenThrow(new RuntimeException("Provider unavailable"));

        when(paymentProvider.lookupPayment("payment-key-105"))
                .thenReturn(approved);

        reconciliationService.reconcileStalePayments();

        verify(paymentProvider).lookupPayment("payment-key-104");
        verify(paymentProvider).lookupPayment("payment-key-105");

        verify(retryService).scheduleRetry(
                eq(104L),
                any(Instant.class)
        );

        verify(finalizationService).finalizePayment(105L, approved);

        verify(paymentProvider, never()).processPayment(anyString());
    }

    @Test
    void shouldScheduleRetryWhenFinalizationFails() {

        PaymentReconciliationCandidate candidate =
                candidate(106L, "payment-key-106");

        PaymentResult approved = new PaymentResult(
                PaymentResult.Outcome.APPROVED,
                "SIM-106",
                null
        );

        givenCandidates(candidate);

        when(paymentProvider.lookupPayment("payment-key-106"))
                .thenReturn(approved);

        doThrow(new RuntimeException("Database unavailable"))
                .when(finalizationService)
                .finalizePayment(106L, approved);

        reconciliationService.reconcileStalePayments();

        verify(retryService).scheduleRetry(
                eq(106L),
                any(Instant.class)
        );

        verify(paymentProvider, never()).processPayment(anyString());
    }

    @Test
    void shouldDoNothingWhenNoPaymentsAreDue() {

        when(paymentRepository
                .findByStatusAndNextReconciliationAtBeforeOrderByNextReconciliationAtAsc(
                        eq(PaymentStatus.PENDING),
                        any(Instant.class),
                        eq(PageRequest.of(0, BATCH_SIZE))
                ))
                .thenReturn(List.of());

        reconciliationService.reconcileStalePayments();

        verifyNoInteractions(paymentProvider);
        verifyNoInteractions(finalizationService);
        verifyNoInteractions(retryService);
    }
}
