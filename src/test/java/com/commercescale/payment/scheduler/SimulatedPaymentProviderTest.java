package com.commercescale.payment.provider;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SimulatedPaymentProviderTest {

    @Test
    void lookupBeforePaymentShouldReturnUnknown() {

        SimulatedPaymentProvider provider =
                new SimulatedPaymentProvider(false);

        PaymentProvider.PaymentResult result =
                provider.lookupPayment("payment-key-1");

        assertEquals(
                PaymentProvider.PaymentResult.Outcome.UNKNOWN,
                result.outcome()
        );

        assertNull(result.providerReference());
    }

    @Test
    void lookupAfterApprovedPaymentShouldReturnSameResult() {

        SimulatedPaymentProvider provider =
                new SimulatedPaymentProvider(false);

        PaymentProvider.PaymentResult processed =
                provider.processPayment("payment-key-2");

        PaymentProvider.PaymentResult lookedUp =
                provider.lookupPayment("payment-key-2");

        assertEquals(
                PaymentProvider.PaymentResult.Outcome.APPROVED,
                lookedUp.outcome()
        );

        assertEquals(
                processed.providerReference(),
                lookedUp.providerReference()
        );
    }

    @Test
    void lookupAfterDeclinedPaymentShouldReturnDeclined() {

        SimulatedPaymentProvider provider =
                new SimulatedPaymentProvider(true);

        provider.processPayment("payment-key-3");

        PaymentProvider.PaymentResult lookedUp =
                provider.lookupPayment("payment-key-3");

        assertEquals(
                PaymentProvider.PaymentResult.Outcome.DECLINED,
                lookedUp.outcome()
        );
    }

    @Test
    void repeatedPaymentProcessingShouldReturnSameResult() {

        SimulatedPaymentProvider provider =
                new SimulatedPaymentProvider(false);

        PaymentProvider.PaymentResult first =
                provider.processPayment("payment-key-4");

        PaymentProvider.PaymentResult second =
                provider.processPayment("payment-key-4");

        assertEquals(first, second);
    }
}