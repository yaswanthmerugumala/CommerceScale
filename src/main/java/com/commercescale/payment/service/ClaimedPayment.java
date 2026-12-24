
package com.commercescale.payment.service;

public record ClaimedPayment(
        Long paymentId,
        String idempotencyKey,
        String claimToken
) {
}
