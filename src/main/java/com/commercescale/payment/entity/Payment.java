
package com.commercescale.payment.entity;

import com.commercescale.order.entity.Order;
import com.commercescale.order.entity.OrderStatus;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(
        name = "payments",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_payment_order_id",
                        columnNames = "order_id"
                ),
                @UniqueConstraint(
                        name = "uk_payment_idempotency_key",
                        columnNames = "idempotency_key"
                ),
                @UniqueConstraint(
                        name = "uk_payment_provider_reference",
                        columnNames = "provider_reference"
                )
        },
        indexes = {
                @Index(
                        name = "idx_payments_status_created",
                        columnList = "status, created_at DESC"
                )
        }
)
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(
            fetch = FetchType.LAZY,
            optional = false
    )
    @JoinColumn(
            name = "order_id",
            nullable = false,
            unique = true,
            foreignKey = @ForeignKey(
                    name = "fk_payments_order"
            )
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
            name = "amount",
            nullable = false,
            precision = 12,
            scale = 2
    )
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(
            name = "status",
            nullable = false,
            length = 20
    )
    private PaymentStatus status;

    @Column(
            name = "provider_reference",
            unique = true,
            length = 100
    )
    private String providerReference;

    @Column(
            name = "failure_reason",
            length = 500
    )
    private String failureReason;

    @Column(
            name = "created_at",
            nullable = false,
            updatable = false
    )
    private Instant createdAt;

    @Column(
            name = "updated_at",
            nullable = false
    )
    private Instant updatedAt;

    @Column(
            name = "next_reconciliation_at",
            nullable = false
    )
    private Instant nextReconciliationAt;

    @Column(
            name = "reconciliation_claim_token",
            length = 36
    )
    private String reconciliationClaimToken;

    @Column(
            name = "reconciliation_lease_until"
    )
    private Instant reconciliationLeaseUntil;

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

        if (order.getStatus() != OrderStatus.PENDING_PAYMENT) {
            throw new IllegalArgumentException(
                    "Only pending-payment orders can be paid"
            );
        }

        String normalizedKey = idempotencyKey == null
                ? null
                : idempotencyKey.trim();

        if (normalizedKey == null
                || normalizedKey.isBlank()
                || normalizedKey.length() > 100) {
            throw new IllegalArgumentException(
                    "A valid idempotency key is required"
            );
        }

        BigDecimal orderAmount = order.getTotalAmount();

        if (orderAmount == null
                || orderAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException(
                    "Payment amount must be positive"
            );
        }

        this.order = order;
        this.idempotencyKey = normalizedKey;
        this.amount = orderAmount;
        this.status = PaymentStatus.PENDING;
    }

    public void markSuccessful(String providerReference) {

        ensurePending();

        if (providerReference == null
                || providerReference.isBlank()
                || providerReference.trim().length() > 100) {
            throw new IllegalArgumentException(
                    "Valid provider reference is required"
            );
        }

        this.providerReference = providerReference.trim();
        this.failureReason = null;
        this.status = PaymentStatus.SUCCESS;

        releaseReconciliationClaim();
    }

    public void markFailed(String failureReason) {

        ensurePending();

        if (failureReason == null || failureReason.isBlank()) {
            throw new IllegalArgumentException(
                    "Failure reason is required"
            );
        }

        String normalizedReason = failureReason.trim();

        if (normalizedReason.length() > 500) {
            normalizedReason = normalizedReason.substring(0, 500);
        }

        this.failureReason = normalizedReason;
        this.status = PaymentStatus.FAILED;

        releaseReconciliationClaim();
    }

    public void scheduleNextReconciliation(Instant nextAttemptAt) {

        ensurePending();

        if (nextAttemptAt == null) {
            throw new IllegalArgumentException(
                    "Next reconciliation time is required"
            );
        }

        this.nextReconciliationAt = nextAttemptAt;
    }

    public void claimForReconciliation(
            String claimToken,
            Instant leaseUntil
    ) {

        ensurePending();

        if (claimToken == null
                || claimToken.isBlank()
                || claimToken.length() > 36) {
            throw new IllegalArgumentException(
                    "Valid reconciliation claim token is required"
            );
        }

        if (leaseUntil == null) {
            throw new IllegalArgumentException(
                    "Reconciliation lease expiry is required"
            );
        }

        this.reconciliationClaimToken = claimToken;
        this.reconciliationLeaseUntil = leaseUntil;
    }

    public boolean ownsReconciliationClaim(String claimToken) {

        return claimToken != null
                && claimToken.equals(reconciliationClaimToken);
    }

    public void releaseReconciliationClaim() {

        this.reconciliationClaimToken = null;
        this.reconciliationLeaseUntil = null;
    }

    private void ensurePending() {

        if (status != PaymentStatus.PENDING) {
            throw new IllegalStateException(
                    "Only pending payments can change state"
            );
        }
    }

    @PrePersist
    protected void onCreate() {

        Instant now = Instant.now();

        createdAt = now;
        updatedAt = now;

        if (nextReconciliationAt == null) {
            nextReconciliationAt = now;
        }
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

    public Instant getNextReconciliationAt() {
        return nextReconciliationAt;
    }

    public String getReconciliationClaimToken() {
        return reconciliationClaimToken;
    }

    public Instant getReconciliationLeaseUntil() {
        return reconciliationLeaseUntil;
    }
}
