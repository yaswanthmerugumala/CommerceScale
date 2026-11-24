package com.commercescale.cart.dto;

import jakarta.validation.constraints.Positive;

public record UpdateCartItemRequest(
        @Positive
        int quantity
) {
}