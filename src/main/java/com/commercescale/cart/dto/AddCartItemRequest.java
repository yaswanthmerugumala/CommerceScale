package com.commercescale.cart.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record AddCartItemRequest(
        @NotNull
        Long productId,

        @Positive
        int quantity
) {
}