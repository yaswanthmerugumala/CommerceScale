
package com.commercescale.cart.controller;

import com.commercescale.cart.dto.AddCartItemRequest;
import com.commercescale.cart.dto.CartItemResponse;
import com.commercescale.cart.dto.UpdateCartItemRequest;
import com.commercescale.cart.service.CartService;
import com.commercescale.identity.service.CurrentUserService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/cart")
public class CartController {

    private final CartService cartService;
    private final CurrentUserService currentUserService;

    public CartController(
            CartService cartService,
            CurrentUserService currentUserService
    ) {
        this.cartService = cartService;
        this.currentUserService = currentUserService;
    }

    @GetMapping
    public List<CartItemResponse> getCart(
            Authentication authentication
    ) {
        Long userId = currentUserService
                .getCurrentUser(authentication)
                .id();

        return cartService.getCart(userId);
    }

    @PostMapping("/items")
    @ResponseStatus(HttpStatus.CREATED)
    public List<CartItemResponse> addItem(
            Authentication authentication,
            @Valid @RequestBody AddCartItemRequest request
    ) {
        Long userId = currentUserService
                .getCurrentUser(authentication)
                .id();

        return cartService.addItem(
                userId,
                request.productId(),
                request.quantity()
        );
    }

    @PutMapping("/items/{productId}")
    public List<CartItemResponse> updateItem(
            Authentication authentication,
            @PathVariable Long productId,
            @Valid @RequestBody UpdateCartItemRequest request
    ) {
        Long userId = currentUserService
                .getCurrentUser(authentication)
                .id();

        return cartService.updateItem(
                userId,
                productId,
                request.quantity()
        );
    }

    @DeleteMapping("/items/{productId}")
    public List<CartItemResponse> removeItem(
            Authentication authentication,
            @PathVariable Long productId
    ) {
        Long userId = currentUserService
                .getCurrentUser(authentication)
                .id();

        return cartService.removeItem(userId, productId);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clearCart(Authentication authentication) {
        Long userId = currentUserService
                .getCurrentUser(authentication)
                .id();

        cartService.clearCart(userId);
    }
}
