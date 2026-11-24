
package com.commercescale.inventory.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "reservations")
public class Reservation {

    public enum Status {
        ACTIVE,
        RELEASED,
        FULFILLED,
        EXPIRED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "inventory_id", nullable = false)
    private Inventory inventory;

    @Column(nullable = false)
    private int quantity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected Reservation() {
    }

    public Reservation(Inventory inventory, int quantity) {
        this(inventory, quantity, Instant.now().plusSeconds(900));
    }

    public Reservation(
            Inventory inventory,
            int quantity,
            Instant expiresAt
    ) {
        if (quantity <= 0) {
            throw new IllegalArgumentException(
                    "Reservation quantity must be positive"
            );
        }

        if (expiresAt == null || !expiresAt.isAfter(Instant.now())) {
            throw new IllegalArgumentException(
                    "Reservation expiration must be in the future"
            );
        }

        this.inventory = inventory;
        this.quantity = quantity;
        this.status = Status.ACTIVE;
        this.expiresAt = expiresAt;
    }

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public Long getId() {
        return id;
    }

    public Inventory getInventory() {
        return inventory;
    }

    public int getQuantity() {
        return quantity;
    }

    public Status getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void release() {
        if (status != Status.ACTIVE) {
            throw new IllegalStateException(
                    "Only active reservations can be released"
            );
        }

        this.status = Status.RELEASED;
    }

    public void fulfill() {
        if (status != Status.ACTIVE) {
            throw new IllegalStateException(
                    "Only active reservations can be fulfilled"
            );
        }

        this.status = Status.FULFILLED;
    }

    public void expire() {
        if (status != Status.ACTIVE) {
            throw new IllegalStateException(
                    "Only active reservations can be expired"
            );
        }

        this.status = Status.EXPIRED;
    }
}
