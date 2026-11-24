
package com.commercescale.cart.service;

import com.commercescale.cart.dto.CartItemResponse;
import com.commercescale.cart.entity.Cart;
import com.commercescale.cart.entity.CartItem;
import com.commercescale.cart.repository.CartItemRepository;
import com.commercescale.cart.repository.CartRepository;
import com.commercescale.catalog.entity.Product;
import com.commercescale.catalog.repository.ProductRepository;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.repository.UserRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

@Service
public class CartService {

    private final CartRepository cartRepository;
    private final CartItemRepository cartItemRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;

    public CartService(
            CartRepository cartRepository,
            CartItemRepository cartItemRepository,
            ProductRepository productRepository,
            UserRepository userRepository
    ) {
        this.cartRepository = cartRepository;
        this.cartItemRepository = cartItemRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<CartItemResponse> getCart(Long userId) {
        Cart cart = cartRepository.findByUserId(userId)
                .orElse(null);

        if (cart == null) {
            return List.of();
        }

        return cart.getItems().stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public List<CartItemResponse> getCartForCheckout(Long userId) {
        Cart cart = getExistingCart(userId);

        if (cart.getItems().isEmpty()) {
            throw new IllegalArgumentException(
                    "Cannot checkout an empty cart"
            );
        }

        return cart.getItems().stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public List<CartItemResponse> addItem(
            Long userId,
            Long productId,
            int quantity
    ) {
        if (quantity <= 0) {
            throw new IllegalArgumentException(
                    "Quantity must be positive"
            );
        }

        Cart cart = getOrCreateCart(userId);

        Product product = productRepository
                .findByIdAndActiveTrue(productId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Active product not found"
                ));

        CartItem existingItem = cartItemRepository
                .findByCartIdAndProductId(cart.getId(), productId)
                .orElse(null);

        if (existingItem != null) {
            try {
                existingItem.updateQuantity(
                        Math.addExact(
                                existingItem.getQuantity(),
                                quantity
                        )
                );
            } catch (ArithmeticException exception) {
                throw new IllegalArgumentException(
                        "Cart quantity exceeds the supported limit"
                );
            }
        } else {
            cart.addItem(new CartItem(product, quantity));
        }

        return cart.getItems().stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public List<CartItemResponse> updateItem(
            Long userId,
            Long productId,
            int quantity
    ) {
        if (quantity <= 0) {
            throw new IllegalArgumentException(
                    "Quantity must be positive"
            );
        }

        Cart cart = getExistingCart(userId);

        CartItem item = cartItemRepository
                .findByCartIdAndProductId(cart.getId(), productId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Cart item not found"
                ));

        item.updateQuantity(quantity);

        return cart.getItems().stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public List<CartItemResponse> removeItem(
            Long userId,
            Long productId
    ) {
        Cart cart = getExistingCart(userId);

        CartItem item = cartItemRepository
                .findByCartIdAndProductId(cart.getId(), productId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Cart item not found"
                ));

        cart.removeItem(item);

        return cart.getItems().stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public void clearCart(Long userId) {
        Cart cart = getExistingCart(userId);
        cart.clearItems();
    }

    private Cart getOrCreateCart(Long userId) {

        var existingCart = cartRepository
                .findByUserIdForUpdate(userId);

        if (existingCart.isPresent()) {
            return existingCart.get();
        }

        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "User not found"
                ));

        return cartRepository.findByUserIdForUpdate(userId)
                .orElseGet(() ->
                        cartRepository.save(new Cart(user))
                );
    }

    private Cart getExistingCart(Long userId) {
        return cartRepository.findByUserIdForUpdate(userId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Cart not found"
                ));
    }

    private CartItemResponse toResponse(CartItem item) {
        BigDecimal subtotal = item.getProduct().getPrice()
                .multiply(BigDecimal.valueOf(item.getQuantity()));

        return new CartItemResponse(
                item.getProduct().getId(),
                item.getProduct().getName(),
                item.getProduct().getSku(),
                item.getProduct().getPrice(),
                item.getQuantity(),
                subtotal
        );
    }
}
