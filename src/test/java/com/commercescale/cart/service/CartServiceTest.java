
package com.commercescale.cart.service;

import com.commercescale.cart.entity.Cart;
import com.commercescale.cart.entity.CartItem;
import com.commercescale.cart.repository.CartItemRepository;
import com.commercescale.cart.repository.CartRepository;
import com.commercescale.catalog.entity.Product;
import com.commercescale.catalog.repository.ProductRepository;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CartServiceTest {

    @Mock
    private CartRepository cartRepository;

    @Mock
    private CartItemRepository cartItemRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private CartService cartService;

    private Product product;
    private Cart cart;
    private User user;

    @BeforeEach
    void setUp() {
        product = new Product(
                "Mechanical Keyboard",
                "RGB mechanical keyboard",
                "KEYBOARD-001",
                new BigDecimal("2999.00")
        );

        ReflectionTestUtils.setField(product, "id", 10L);

        user = mock(User.class);

        cart = new Cart(user);
        ReflectionTestUtils.setField(cart, "id", 1L);
    }

    @Test
    void addItemShouldCreateCartWhenUserHasNoCart() {
        when(cartRepository.findByUserIdForUpdate(1L))
                .thenReturn(Optional.empty());

        when(userRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(user));

        when(cartRepository.save(any(Cart.class)))
                .thenAnswer(invocation -> {
                    Cart savedCart = invocation.getArgument(0);
                    ReflectionTestUtils.setField(
                            savedCart, "id", 1L
                    );
                    return savedCart;
                });

        when(productRepository.findByIdAndActiveTrue(10L))
                .thenReturn(Optional.of(product));

        var response = cartService.addItem(1L, 10L, 2);

        assertEquals(1, response.size());
        assertEquals(2, response.get(0).quantity());
        assertEquals(
                new BigDecimal("5998.00"),
                response.get(0).subtotal()
        );

        verify(cartRepository).save(any(Cart.class));
    }

    @Test
    void addItemShouldIncreaseQuantityForExistingProduct() {
        CartItem item = new CartItem(product, 2);
        cart.addItem(item);

        when(cartRepository.findByUserIdForUpdate(1L))
                .thenReturn(Optional.of(cart));

        when(productRepository.findByIdAndActiveTrue(10L))
                .thenReturn(Optional.of(product));

        when(cartItemRepository.findByCartIdAndProductId(1L, 10L))
                .thenReturn(Optional.of(item));

        var response = cartService.addItem(1L, 10L, 3);

        assertEquals(1, response.size());
        assertEquals(5, response.get(0).quantity());

        verify(cartRepository, never()).save(any(Cart.class));
    }

    @Test
    void updateItemShouldReplaceExistingQuantity() {
        CartItem item = new CartItem(product, 2);
        cart.addItem(item);

        when(cartRepository.findByUserIdForUpdate(1L))
                .thenReturn(Optional.of(cart));

        when(cartItemRepository.findByCartIdAndProductId(1L, 10L))
                .thenReturn(Optional.of(item));

        var response = cartService.updateItem(1L, 10L, 7);

        assertEquals(1, response.size());
        assertEquals(7, response.get(0).quantity());
    }

    @Test
    void removeItemShouldRemoveOnlyRequestedProduct() {
        CartItem item = new CartItem(product, 2);
        CartItem anotherItem = new CartItem(
                new Product(
                        "Wireless Mouse",
                        "Wireless mouse",
                        "MOUSE-001",
                        new BigDecimal("999.00")
                ),
                1
        );

        cart.addItem(item);
        cart.addItem(anotherItem);

        when(cartRepository.findByUserIdForUpdate(1L))
                .thenReturn(Optional.of(cart));

        when(cartItemRepository.findByCartIdAndProductId(1L, 10L))
                .thenReturn(Optional.of(item));

        var response = cartService.removeItem(1L, 10L);

        assertEquals(1, response.size());
        assertEquals("MOUSE-001", response.get(0).sku());
        assertEquals(1, cart.getItems().size());
    }

    @Test
    void clearCartShouldRemoveAllItems() {
        cart.addItem(new CartItem(product, 2));

        when(cartRepository.findByUserIdForUpdate(1L))
                .thenReturn(Optional.of(cart));

        cartService.clearCart(1L);

        assertTrue(cart.getItems().isEmpty());
    }

    @Test
    void addItemShouldRejectNonPositiveQuantity() {
        assertThrows(
                IllegalArgumentException.class,
                () -> cartService.addItem(1L, 10L, 0)
        );

        verifyNoInteractions(cartRepository);
        verifyNoInteractions(productRepository);
    }
}
