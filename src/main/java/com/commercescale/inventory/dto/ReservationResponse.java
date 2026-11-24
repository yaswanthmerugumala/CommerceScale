
package com.commercescale.inventory.dto;

import com.commercescale.inventory.entity.Reservation;

import java.time.Instant;

public record ReservationResponse(
        Long id,
        Long productId,
        String productName,
        String sku,
        int quantity,
        Reservation.Status status,
        Instant createdAt,
        Instant expiresAt
) {
}
