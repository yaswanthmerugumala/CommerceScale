
package com.commercescale.payment.entity;

import com.commercescale.order.entity.Order;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "payments")
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "order_id",
            nullable = false,
            unique = true
    )
    private Order order;

    @Column(
            name = "idempotency_key",
            nullable = false,
            unique = true,
            length = 100
    )
    private String idempotencyKey;

    @Column(
            nullable = false,
            precision = 12,
            scale = 2
    )
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentStatus status;

    @Column(name = "provider_reference", unique = true, length = 100)
    private String providerReference;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Payment() {
    }

    public Payment(Order order, String idempotencyKey) {
        if (order == null) {
            throw new IllegalArgumentException("Order is required");
        }

        if (order.getId() == null) {
            throw new IllegalArgumentException(
                    "Order must be persisted before creating payment"
            );
        }

        if (order.getStatus() !=
                com.commercescale.order.entity.OrderStatus.PENDING_PAYMENT) {
            throw new IllegalArgumentException(
                    "Only pending-payment orders can be paid"
            );
        }

        if (idempotencyKey == null ||
                idempotencyKey.isBlank() ||
                idempotencyKey.length() > 100) {
            throw new IllegalArgumentException(
                    "A valid idempotency key is required"
            );
        }

        if (order.getTotalAmount() == null ||
                order.getTotalAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException(
                    "Payment amount must be positive"
            );
        }

        this.order = order;
        this.idempotencyKey = idempotencyKey;
        this.amount = order.getTotalAmount();
        this.status = PaymentStatus.PENDING;
    }

    public void markSuccessful(String providerReference) {
        if (status != PaymentStatus.PENDING) {
            throw new IllegalStateException(
                    "Only pending payments can succeed"
            );
        }

        if (providerReference == null ||
                providerReference.isBlank() ||
                providerReference.length() > 100) {
            throw new IllegalArgumentException(
                    "Valid provider reference is required"
            );
        }

        this.providerReference = providerReference;
        this.failureReason = null;
        this.status = PaymentStatus.SUCCESS;
    }

    public void markFailed(String failureReason) {
        if (status != PaymentStatus.PENDING) {
            throw new IllegalStateException(
                    "Only pending payments can fail"
            );
        }

        if (failureReason == null || failureReason.isBlank()) {
            throw new IllegalArgumentException(
                    "Failure reason is required"
            );
        }

        if (failureReason.length() > 500) {
            throw new IllegalArgumentException(
                    "Failure reason cannot exceed 500 characters"
            );
        }

        this.failureReason = failureReason;
        this.status = PaymentStatus.FAILED;
    }

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public String getProviderReference() {
        return providerReference;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
