
package com.commercescale.order.entity;

import com.commercescale.catalog.entity.Product;
import com.commercescale.inventory.entity.Reservation;
import jakarta.persistence.*;

import java.math.BigDecimal;

@Entity
@Table(name = "order_items")
public class OrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reservation_id", nullable = false, unique = true)
    private Reservation reservation;

    @Column(name = "product_name", nullable = false, length = 200)
    private String productName;

    @Column(nullable = false, length = 64)
    private String sku;

    @Column(name = "unit_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal unitPrice;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "line_total", nullable = false, precision = 12, scale = 2)
    private BigDecimal lineTotal;

    protected OrderItem() {
    }

    public OrderItem(
            Order order,
            Product product,
            Reservation reservation,
            String productName,
            String sku,
            BigDecimal unitPrice,
            int quantity
    ) {

        if (order == null || product == null || reservation == null) {
            throw new IllegalArgumentException(
                    "Order, product and reservation are required"
            );
        }

        if (productName == null || productName.isBlank()
                || sku == null || sku.isBlank()) {
            throw new IllegalArgumentException(
                    "Product name and SKU are required"
            );
        }

        if (unitPrice == null || unitPrice.signum() <= 0) {
            throw new IllegalArgumentException(
                    "Unit price must be positive"
            );
        }

        if (quantity <= 0) {
            throw new IllegalArgumentException(
                    "Quantity must be positive"
            );
        }

        if (reservation.getQuantity() != quantity) {
            throw new IllegalArgumentException(
                    "Order quantity must match reservation quantity"
            );
        }

        if (reservation.getStatus() != Reservation.Status.ACTIVE) {
            throw new IllegalArgumentException(
                    "Only active reservations can be added to an order"
            );
        }

        Long reservationProductId = reservation
                .getInventory()
                .getProduct()
                .getId();

        if (!product.getId().equals(reservationProductId)) {
            throw new IllegalArgumentException(
                    "Reservation does not belong to the specified product"
            );
        }

        this.order = order;
        this.product = product;
        this.reservation = reservation;
        this.productName = productName;
        this.sku = sku;
        this.unitPrice = unitPrice;
        this.quantity = quantity;
        this.lineTotal = unitPrice.multiply(BigDecimal.valueOf(quantity));
    }

    public Long getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public Product getProduct() {
        return product;
    }

    public Reservation getReservation() {
        return reservation;
    }

    public String getProductName() {
        return productName;
    }

    public String getSku() {
        return sku;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public int getQuantity() {
        return quantity;
    }

    public BigDecimal getLineTotal() {
        return lineTotal;
    }
}
