
package com.commercescale.inventory.dto;

import java.time.Instant;

public record InventoryResponse(
        Long id,
        Long productId,
        String productName,
        String sku,
        int availableQuantity,
        int reservedQuantity,
        Long version,
        Instant createdAt,
        Instant updatedAt
) {}
