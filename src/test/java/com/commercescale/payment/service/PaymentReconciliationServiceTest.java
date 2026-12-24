
package com.commercescale.payment.service;

import com.commercescale.payment.provider.PaymentProvider;
import com.commercescale.payment.provider.PaymentProvider.PaymentResult;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentReconciliationServiceTest {

    @Mock
    private PaymentReconciliationClaimService claimService;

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
                claimService,
                paymentProvider,
                finalizationService,
                retryService,
                120000L,
                120000L
        );

        when(claimService.getBatchSize()).thenReturn(10);
    }

    private ClaimedPayment claimedPayment(
            Long id,
            String idempotencyKey,
            String claimToken
    ) {
        return new ClaimedPayment(
                id,
                idempotencyKey,
                claimToken
        );
    }

    private void returnOneClaim(ClaimedPayment claimed) {
        when(claimService.claimNextDuePayment())
                .thenReturn(
                        Optional.of(claimed),
                        Optional.empty()
                );
    }

    @Test
    void shouldFinalizeApprovedPayment() {

        ClaimedPayment claimed = claimedPayment(
                100L,
                "payment-key-100",
                "claim-token-100"
        );

        PaymentResult approved = new PaymentResult(
                PaymentResult.Outcome.APPROVED,
                "SIM-100",
                null
        );

        returnOneClaim(claimed);

        when(paymentProvider.lookupPayment("payment-key-100"))
                .thenReturn(approved);

        reconciliationService.reconcileStalePayments();

        verify(claimService, times(2)).claimNextDuePayment();

        verify(paymentProvider).lookupPayment("payment-key-100");

        verify(finalizationService).finalizePayment(
                100L,
                "claim-token-100",
                approved
        );

        verifyNoInteractions(retryService);

        verify(paymentProvider, never()).processPayment(anyString());
    }

    @Test
    void shouldFinalizeDeclinedPayment() {

        ClaimedPayment claimed = claimedPayment(
                101L,
                "payment-key-101",
                "claim-token-101"
        );

        PaymentResult declined = new PaymentResult(
                PaymentResult.Outcome.DECLINED,
                null,
                "Insufficient funds"
        );

        returnOneClaim(claimed);

        when(paymentProvider.lookupPayment("payment-key-101"))
                .thenReturn(declined);

        reconciliationService.reconcileStalePayments();

        verify(claimService, times(2)).claimNextDuePayment();

        verify(finalizationService).finalizePayment(
                101L,
                "claim-token-101",
                declined
        );

        verifyNoInteractions(retryService);

        verify(paymentProvider, never()).processPayment(anyString());
    }

    @Test
    void shouldScheduleRetryWhenProviderReturnsUnknown() {

        ClaimedPayment claimed = claimedPayment(
                102L,
                "payment-key-102",
                "claim-token-102"
        );

        PaymentResult unknown = new PaymentResult(
                PaymentResult.Outcome.UNKNOWN,
                null,
                null
        );

        returnOneClaim(claimed);

        when(paymentProvider.lookupPayment("payment-key-102"))
                .thenReturn(unknown);

        reconciliationService.reconcileStalePayments();

        verify(claimService, times(2)).claimNextDuePayment();

        verify(paymentProvider).lookupPayment("payment-key-102");

        verifyNoInteractions(finalizationService);

        verify(retryService).scheduleRetry(
                102L,
                "claim-token-102"
        );

        verify(paymentProvider, never()).processPayment(anyString());
    }

    @Test
    void shouldScheduleRetryWhenProviderLookupFails() {

        ClaimedPayment claimed = claimedPayment(
                103L,
                "payment-key-103",
                "claim-token-103"
        );

        returnOneClaim(claimed);

        when(paymentProvider.lookupPayment("payment-key-103"))
                .thenThrow(new RuntimeException("Provider unavailable"));

        reconciliationService.reconcileStalePayments();

        verify(claimService, times(2)).claimNextDuePayment();

        verify(retryService).scheduleRetry(
                103L,
                "claim-token-103"
        );

        verifyNoInteractions(finalizationService);

        verify(paymentProvider, never()).processPayment(anyString());
    }

    @Test
    void shouldContinueProcessingWhenOneProviderLookupFails() {

        ClaimedPayment first = claimedPayment(
                104L,
                "payment-key-104",
                "claim-token-104"
        );

        ClaimedPayment second = claimedPayment(
                105L,
                "payment-key-105",
                "claim-token-105"
        );

        PaymentResult approved = new PaymentResult(
                PaymentResult.Outcome.APPROVED,
                "SIM-105",
                null
        );

        when(claimService.claimNextDuePayment())
                .thenReturn(
                        Optional.of(first),
                        Optional.of(second),
                        Optional.empty()
                );

        when(paymentProvider.lookupPayment("payment-key-104"))
                .thenThrow(new RuntimeException("Provider unavailable"));

        when(paymentProvider.lookupPayment("payment-key-105"))
                .thenReturn(approved);

        reconciliationService.reconcileStalePayments();

        verify(paymentProvider).lookupPayment("payment-key-104");
        verify(paymentProvider).lookupPayment("payment-key-105");

        verify(retryService).scheduleRetry(
                104L,
                "claim-token-104"
        );

        verify(finalizationService).finalizePayment(
                105L,
                "claim-token-105",
                approved
        );

        verify(claimService, times(3)).claimNextDuePayment();

        verify(paymentProvider, never()).processPayment(anyString());
    }

    @Test
    void shouldScheduleRetryWhenFinalizationFails() {

        ClaimedPayment claimed = claimedPayment(
                106L,
                "payment-key-106",
                "claim-token-106"
        );

        PaymentResult approved = new PaymentResult(
                PaymentResult.Outcome.APPROVED,
                "SIM-106",
                null
        );

        returnOneClaim(claimed);

        when(paymentProvider.lookupPayment("payment-key-106"))
                .thenReturn(approved);

        doThrow(new RuntimeException("Database unavailable"))
                .when(finalizationService)
                .finalizePayment(
                        106L,
                        "claim-token-106",
                        approved
                );

        reconciliationService.reconcileStalePayments();

        verify(claimService, times(2)).claimNextDuePayment();

        verify(retryService).scheduleRetry(
                106L,
                "claim-token-106"
        );

        verify(paymentProvider, never()).processPayment(anyString());
    }

    @Test
    void shouldDoNothingWhenNoPaymentsAreClaimed() {

        when(claimService.claimNextDuePayment())
                .thenReturn(Optional.empty());

        reconciliationService.reconcileStalePayments();

        verify(claimService).claimNextDuePayment();

        verifyNoInteractions(paymentProvider);
        verifyNoInteractions(finalizationService);
        verifyNoInteractions(retryService);
    }

    @Test
    void shouldStopAfterConfiguredBatchSize() {

        ClaimedPayment claimed = claimedPayment(
                107L,
                "payment-key-107",
                "claim-token-107"
        );

        when(claimService.getBatchSize()).thenReturn(2);

        when(claimService.claimNextDuePayment())
                .thenReturn(
                        Optional.of(claimed),
                        Optional.of(claimed)
                );

        PaymentResult unknown = new PaymentResult(
                PaymentResult.Outcome.UNKNOWN,
                null,
                null
        );

        when(paymentProvider.lookupPayment("payment-key-107"))
                .thenReturn(unknown);

        reconciliationService.reconcileStalePayments();

        verify(claimService, times(2)).claimNextDuePayment();

        verify(paymentProvider, times(2))
                .lookupPayment("payment-key-107");
    }
}
