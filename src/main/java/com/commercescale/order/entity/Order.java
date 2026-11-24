
package com.commercescale.order.entity;

import com.commercescale.identity.entity.User;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "orders")
public class Order {

    private static final BigDecimal MAX_TOTAL_AMOUNT =
            new BigDecimal("9999999999.99");

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private OrderStatus status;

    @Column(name = "total_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<OrderItem> items = new ArrayList<>();

    protected Order() {
    }

    public Order(User user) {
        if (user == null) {
            throw new IllegalArgumentException("User is required");
        }

        this.user = user;
        this.status = OrderStatus.PENDING_PAYMENT;
        this.totalAmount = BigDecimal.ZERO;
    }

    public void addItem(OrderItem item) {
        if (item == null) {
            throw new IllegalArgumentException("Order item is required");
        }

        if (item.getOrder() != this) {
            throw new IllegalArgumentException(
                    "Order item must belong to this order"
            );
        }

        boolean duplicateProduct = items.stream()
                .anyMatch(existing ->
                        existing.getProduct().getId()
                                .equals(item.getProduct().getId())
                );

        if (duplicateProduct) {
            throw new IllegalArgumentException(
                    "An order cannot contain duplicate products"
            );
        }

        BigDecimal updatedTotal = totalAmount.add(item.getLineTotal());

        if (updatedTotal.compareTo(MAX_TOTAL_AMOUNT) > 0) {
            throw new IllegalArgumentException(
                    "Order total exceeds the supported limit"
            );
        }

        items.add(item);
        totalAmount = updatedTotal;
    }

    public void confirm() {
        if (items.isEmpty()) {
            throw new IllegalStateException(
                    "An order without items cannot be confirmed"
            );
        }

        transitionFromPending(OrderStatus.CONFIRMED);
    }

    public void cancel() {
        transitionFromPending(OrderStatus.CANCELLED);
    }

    public void expire() {
        transitionFromPending(OrderStatus.EXPIRED);
    }

    public void complete() {
        if (status != OrderStatus.CONFIRMED) {
            throw new IllegalStateException(
                    "Only confirmed orders can be completed"
            );
        }

        status = OrderStatus.COMPLETED;
    }

    private void transitionFromPending(OrderStatus newStatus) {
        if (status != OrderStatus.PENDING_PAYMENT) {
            throw new IllegalStateException(
                    "Only pending payment orders can change to " + newStatus
            );
        }

        status = newStatus;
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

    public User getUser() {
        return user;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public List<OrderItem> getItems() {
        return List.copyOf(items);
    }
}
