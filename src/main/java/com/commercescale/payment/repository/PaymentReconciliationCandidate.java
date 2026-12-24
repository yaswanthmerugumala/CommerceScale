package com.commercescale.payment.repository;

public interface PaymentReconciliationCandidate {

    Long getId();

    String getIdempotencyKey();
}