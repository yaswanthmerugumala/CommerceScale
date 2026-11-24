
package com.commercescale.order.service;

import com.commercescale.cart.dto.CartItemResponse;
import com.commercescale.cart.service.CartService;
import com.commercescale.catalog.entity.Product;
import com.commercescale.catalog.repository.ProductRepository;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.repository.UserRepository;
import com.commercescale.inventory.dto.ReservationResponse;
import com.commercescale.inventory.entity.Inventory;
import com.commercescale.inventory.entity.Reservation;
import com.commercescale.inventory.repository.ReservationRepository;
import com.commercescale.inventory.service.ReservationService;
import com.commercescale.order.dto.OrderResponse;
import com.commercescale.order.entity.Order;
import com.commercescale.order.entity.OrderStatus;
import com.commercescale.order.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private CartService cartService;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ReservationService reservationService;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private ReservationRepository reservationRepository;

    @InjectMocks
    private OrderService orderService;

    private User user;
    private Product product;
    private Reservation reservation;

    @BeforeEach
    void setUp() {
        user = mock(User.class);

        product = new Product(
                "Mechanical Keyboard",
                "RGB mechanical keyboard",
                "KEYBOARD-001",
                new BigDecimal("2999.00")
        );

        ReflectionTestUtils.setField(product, "id", 10L);

        Inventory inventory = new Inventory(product, 100);

        reservation = new Reservation(
                inventory,
                2,
                Instant.now().plusSeconds(900)
        );
    }

    @Test
    void checkoutShouldCreateOrderAndClearCart() {

        // Arrange: Prepare the user's cart.
        CartItemResponse cartItem = new CartItemResponse(
                10L,
                "Mechanical Keyboard",
                "KEYBOARD-001",
                new BigDecimal("2999.00"),
                2,
                new BigDecimal("5998.00")
        );

        when(cartService.getCartForCheckout(1L))
                .thenReturn(List.of(cartItem));

        when(userRepository.findById(1L))
                .thenReturn(Optional.of(user));

        // Arrange: Lock and retrieve the active product.
        when(productRepository.findByIdAndActiveTrueForUpdate(10L))
                .thenReturn(Optional.of(product));

        // Arrange: Mock the inventory reservation.
        ReservationResponse reservationResponse =
                new ReservationResponse(
                        100L,
                        10L,
                        "Mechanical Keyboard",
                        "KEYBOARD-001",
                        2,
                        Reservation.Status.ACTIVE,
                        Instant.now(),
                        Instant.now().plusSeconds(900)
                );

        when(reservationService.reserve(10L, 2))
                .thenReturn(reservationResponse);

        when(reservationRepository.findById(100L))
                .thenReturn(Optional.of(reservation));

        // Arrange: Simulate saving the order.
        when(orderRepository.save(any()))
                .thenAnswer(invocation -> {
                    var savedOrder = invocation.getArgument(0);
                    ReflectionTestUtils.setField(
                            savedOrder,
                            "id",
                            500L
                    );
                    return savedOrder;
                });

        // Act: Execute checkout.
        OrderResponse response = orderService.checkout(1L);

        // Assert: Verify the returned order.
        assertNotNull(response);
        assertEquals(500L, response.orderId());
        assertEquals(OrderStatus.PENDING_PAYMENT, response.status());

        assertEquals(
                new BigDecimal("5998.00"),
                response.totalAmount()
        );

        assertEquals(1, response.items().size());

        assertEquals(
                "KEYBOARD-001",
                response.items().get(0).sku()
        );

        assertEquals(2, response.items().get(0).quantity());

        // Assert: Verify checkout interactions.
        verify(reservationService).reserve(10L, 2);
        verify(orderRepository).save(any());
        verify(cartService).clearCart(1L);
    }

    @Test
    void checkoutShouldNotClearCartWhenInventoryReservationFails() {

        // Arrange: Prepare the user's cart.
        CartItemResponse cartItem = new CartItemResponse(
                10L,
                "Mechanical Keyboard",
                "KEYBOARD-001",
                new BigDecimal("2999.00"),
                2,
                new BigDecimal("5998.00")
        );

        when(cartService.getCartForCheckout(1L))
                .thenReturn(List.of(cartItem));

        when(userRepository.findById(1L))
                .thenReturn(Optional.of(user));

        when(productRepository.findByIdAndActiveTrueForUpdate(10L))
                .thenReturn(Optional.of(product));

        when(reservationService.reserve(10L, 2))
                .thenThrow(new IllegalArgumentException(
                        "Insufficient available inventory"
                ));

        // Act and Assert: Checkout must fail.
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> orderService.checkout(1L)
        );

        assertEquals(
                "Insufficient available inventory",
                exception.getMessage()
        );

        // Verify that no order was saved and the cart was preserved.
        verify(orderRepository, never()).save(any());
        verify(cartService, never()).clearCart(1L);
    }

    @Test
    void checkoutShouldFailWhenProductIsInactive() {

        // Arrange: Prepare the user's cart.
        CartItemResponse cartItem = new CartItemResponse(
                10L,
                "Mechanical Keyboard",
                "KEYBOARD-001",
                new BigDecimal("2999.00"),
                2,
                new BigDecimal("5998.00")
        );

        when(cartService.getCartForCheckout(1L))
                .thenReturn(List.of(cartItem));

        when(userRepository.findById(1L))
                .thenReturn(Optional.of(user));

        when(productRepository.findByIdAndActiveTrueForUpdate(10L))
                .thenReturn(Optional.empty());

        // Act and Assert: Checkout must reject the unavailable product.
        assertThrows(
                jakarta.persistence.EntityNotFoundException.class,
                () -> orderService.checkout(1L)
        );

        // Verify that no reservation or order was created.
        verify(reservationService, never()).reserve(any(), anyInt());
        verify(orderRepository, never()).save(any());

        // The customer's cart must remain unchanged.
        verify(cartService, never()).clearCart(1L);
    }

    @Test
    void checkoutShouldFailWhenCartIsEmpty() {

        // Arrange: Return an empty cart.
        when(cartService.getCartForCheckout(1L))
                .thenThrow(new IllegalStateException("Cart is empty"));

        // Act and Assert.
        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> orderService.checkout(1L)
        );

        assertEquals("Cart is empty", exception.getMessage());

        // Verify that checkout did not proceed.
        verifyNoInteractions(userRepository);
        verifyNoInteractions(productRepository);
        verifyNoInteractions(reservationService);
        verifyNoInteractions(orderRepository);

        verify(cartService, never()).clearCart(1L);
    }

    @Test
    void checkoutShouldFailWhenUserDoesNotExist() {

        // Arrange: Prepare the user's cart.
        CartItemResponse cartItem = new CartItemResponse(
                10L,
                "Mechanical Keyboard",
                "KEYBOARD-001",
                new BigDecimal("2999.00"),
                2,
                new BigDecimal("5998.00")
        );

        when(cartService.getCartForCheckout(999L))
                .thenReturn(List.of(cartItem));

        when(userRepository.findById(999L))
                .thenReturn(Optional.empty());

        // Act and Assert.
        jakarta.persistence.EntityNotFoundException exception =
                assertThrows(
                        jakarta.persistence.EntityNotFoundException.class,
                        () -> orderService.checkout(999L)
                );

        assertEquals("User not found: 999", exception.getMessage());

        // Verify checkout stopped before product and inventory processing.
        verifyNoInteractions(productRepository);
        verifyNoInteractions(reservationService);
        verifyNoInteractions(reservationRepository);
        verifyNoInteractions(orderRepository);

        verify(cartService, never()).clearCart(999L);
    }

    @Test
    void checkoutShouldProcessMultipleProductsInSortedOrder() {

        // Arrange: Create a second product.
        Product secondProduct = new Product(
                "Wireless Mouse",
                "Wireless gaming mouse",
                "MOUSE-001",
                new BigDecimal("999.00")
        );

        ReflectionTestUtils.setField(secondProduct, "id", 20L);

        CartItemResponse firstCartItem = new CartItemResponse(
                20L,
                "Wireless Mouse",
                "MOUSE-001",
                new BigDecimal("999.00"),
                1,
                new BigDecimal("999.00")
        );

        CartItemResponse secondCartItem = new CartItemResponse(
                10L,
                "Mechanical Keyboard",
                "KEYBOARD-001",
                new BigDecimal("2999.00"),
                2,
                new BigDecimal("5998.00")
        );

        // Deliberately provide the cart items in reverse order.
        when(cartService.getCartForCheckout(1L))
                .thenReturn(List.of(firstCartItem, secondCartItem));

        when(userRepository.findById(1L))
                .thenReturn(Optional.of(user));

        // Products must be retrieved in ascending ID order.
        when(productRepository.findByIdAndActiveTrueForUpdate(10L))
                .thenReturn(Optional.of(product));

        when(productRepository.findByIdAndActiveTrueForUpdate(20L))
                .thenReturn(Optional.of(secondProduct));

        // Arrange: Create the second reservation.
        Inventory secondInventory = new Inventory(secondProduct, 50);

        Reservation secondReservation = new Reservation(
                secondInventory,
                1,
                Instant.now().plusSeconds(900)
        );

        ReservationResponse firstReservationResponse =
                new ReservationResponse(
                        100L,
                        10L,
                        "Mechanical Keyboard",
                        "KEYBOARD-001",
                        2,
                        Reservation.Status.ACTIVE,
                        Instant.now(),
                        Instant.now().plusSeconds(900)
                );

        ReservationResponse secondReservationResponse =
                new ReservationResponse(
                        200L,
                        20L,
                        "Wireless Mouse",
                        "MOUSE-001",
                        1,
                        Reservation.Status.ACTIVE,
                        Instant.now(),
                        Instant.now().plusSeconds(900)
                );

        when(reservationService.reserve(10L, 2))
                .thenReturn(firstReservationResponse);

        when(reservationService.reserve(20L, 1))
                .thenReturn(secondReservationResponse);

        when(reservationRepository.findById(100L))
                .thenReturn(Optional.of(reservation));

        when(reservationRepository.findById(200L))
                .thenReturn(Optional.of(secondReservation));

        // Arrange: Simulate saving the order.
        when(orderRepository.save(any()))
                .thenAnswer(invocation -> {
                    var savedOrder = invocation.getArgument(0);
                    ReflectionTestUtils.setField(savedOrder, "id", 500L);
                    return savedOrder;
                });

        // Act.
        OrderResponse response = orderService.checkout(1L);

        // Assert: Verify the combined order.
        assertEquals(500L, response.orderId());
        assertEquals(OrderStatus.PENDING_PAYMENT, response.status());

        assertEquals(
                new BigDecimal("6997.00"),
                response.totalAmount()
        );

        assertEquals(2, response.items().size());

        // Verify item ordering.
        assertEquals(10L, response.items().get(0).productId());
        assertEquals(20L, response.items().get(1).productId());

        // Verify both reservations were created.
        var reservationOrder = inOrder(reservationService);

        reservationOrder.verify(reservationService).reserve(10L, 2);
        reservationOrder.verify(reservationService).reserve(20L, 1);

        verify(orderRepository).save(any());
        verify(cartService).clearCart(1L);
    }

    @Test
    void checkoutShouldFailWhenCreatedReservationCannotBeRetrieved() {

        // Arrange: Prepare the user's cart.
        CartItemResponse cartItem = new CartItemResponse(
                10L,
                "Mechanical Keyboard",
                "KEYBOARD-001",
                new BigDecimal("2999.00"),
                2,
                new BigDecimal("5998.00")
        );

        when(cartService.getCartForCheckout(1L))
                .thenReturn(List.of(cartItem));

        when(userRepository.findById(1L))
                .thenReturn(Optional.of(user));

        when(productRepository.findByIdAndActiveTrueForUpdate(10L))
                .thenReturn(Optional.of(product));

        ReservationResponse reservationResponse =
                new ReservationResponse(
                        100L,
                        10L,
                        "Mechanical Keyboard",
                        "KEYBOARD-001",
                        2,
                        Reservation.Status.ACTIVE,
                        Instant.now(),
                        Instant.now().plusSeconds(900)
                );

        when(reservationService.reserve(10L, 2))
                .thenReturn(reservationResponse);

        when(reservationRepository.findById(100L))
                .thenReturn(Optional.empty());

        // Act and Assert.
        jakarta.persistence.EntityNotFoundException exception =
                assertThrows(
                        jakarta.persistence.EntityNotFoundException.class,
                        () -> orderService.checkout(1L)
                );

        assertEquals("Reservation not found: 100", exception.getMessage());

        // Verify that no order was saved and the cart was preserved.
        verify(orderRepository, never()).save(any());
        verify(cartService, never()).clearCart(1L);
    }

    @Test
    void checkoutShouldUseCurrentProductPriceInsteadOfCartPrice() {

        // The cart contains the old price.
        CartItemResponse cartItem = new CartItemResponse(
                10L,
                "Mechanical Keyboard",
                "KEYBOARD-001",
                new BigDecimal("2999.00"),
                2,
                new BigDecimal("5998.00")
        );

        when(cartService.getCartForCheckout(1L))
                .thenReturn(List.of(cartItem));

        when(userRepository.findById(1L))
                .thenReturn(Optional.of(user));

        // The current catalog price is different.
        Product updatedProduct = new Product(
                "Mechanical Keyboard",
                "RGB mechanical keyboard",
                "KEYBOARD-001",
                new BigDecimal("3199.00")
        );

        ReflectionTestUtils.setField(updatedProduct, "id", 10L);

        when(productRepository.findByIdAndActiveTrueForUpdate(10L))
                .thenReturn(Optional.of(updatedProduct));

        when(reservationService.reserve(10L, 2))
                .thenReturn(new ReservationResponse(
                        100L,
                        10L,
                        "Mechanical Keyboard",
                        "KEYBOARD-001",
                        2,
                        Reservation.Status.ACTIVE,
                        Instant.now(),
                        Instant.now().plusSeconds(900)
                ));

        Inventory inventory = new Inventory(updatedProduct, 100);
        Reservation currentReservation = new Reservation(
                inventory,
                2,
                Instant.now().plusSeconds(900)
        );

        when(reservationRepository.findById(100L))
                .thenReturn(Optional.of(currentReservation));

        when(orderRepository.save(any()))
                .thenAnswer(invocation -> {
                    var savedOrder = invocation.getArgument(0);
                    ReflectionTestUtils.setField(savedOrder, "id", 500L);
                    return savedOrder;
                });

        // Execute checkout.
        OrderResponse response = orderService.checkout(1L);

        // The order must use the current catalog price.
        assertEquals(
                new BigDecimal("6398.00"),
                response.totalAmount()
        );

        assertEquals(
                new BigDecimal("3199.00"),
                response.items().get(0).unitPrice()
        );

        verify(cartService).clearCart(1L);
    }

    @Test
    void checkoutShouldNotSaveOrderWhenSecondProductReservationFails() {

        Product secondProduct = new Product(
                "Wireless Mouse",
                "Wireless gaming mouse",
                "MOUSE-001",
                new BigDecimal("999.00")
        );

        ReflectionTestUtils.setField(secondProduct, "id", 20L);

        CartItemResponse keyboardItem = new CartItemResponse(
                10L,
                "Mechanical Keyboard",
                "KEYBOARD-001",
                new BigDecimal("2999.00"),
                2,
                new BigDecimal("5998.00")
        );

        CartItemResponse mouseItem = new CartItemResponse(
                20L,
                "Wireless Mouse",
                "MOUSE-001",
                new BigDecimal("999.00"),
                1,
                new BigDecimal("999.00")
        );

        when(cartService.getCartForCheckout(1L))
                .thenReturn(List.of(mouseItem, keyboardItem));

        when(userRepository.findById(1L))
                .thenReturn(Optional.of(user));

        when(productRepository.findByIdAndActiveTrueForUpdate(10L))
                .thenReturn(Optional.of(product));

        when(productRepository.findByIdAndActiveTrueForUpdate(20L))
                .thenReturn(Optional.of(secondProduct));

        ReservationResponse firstReservationResponse =
                new ReservationResponse(
                        100L,
                        10L,
                        "Mechanical Keyboard",
                        "KEYBOARD-001",
                        2,
                        Reservation.Status.ACTIVE,
                        Instant.now(),
                        Instant.now().plusSeconds(900)
                );

        when(reservationService.reserve(10L, 2))
                .thenReturn(firstReservationResponse);

        when(reservationRepository.findById(100L))
                .thenReturn(Optional.of(reservation));

        when(reservationService.reserve(20L, 1))
                .thenThrow(new IllegalArgumentException(
                        "Insufficient available inventory"
                ));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> orderService.checkout(1L)
        );

        assertEquals(
                "Insufficient available inventory",
                exception.getMessage()
        );

        // Both products must have been processed in sorted order.
        var productOrder = inOrder(productRepository);

        productOrder.verify(productRepository)
                .findByIdAndActiveTrueForUpdate(10L);

        productOrder.verify(productRepository)
                .findByIdAndActiveTrueForUpdate(20L);

        // No order should be persisted and the cart must remain intact.
        verify(orderRepository, never()).save(any());
        verify(cartService, never()).clearCart(1L);
    }

    // ---------------------------------------------------------
    // Order retrieval tests
    // ---------------------------------------------------------

    private Order createTestOrder(Long orderId) {

        Order order = new Order(user);

        ReflectionTestUtils.setField(order, "id", orderId);
        ReflectionTestUtils.setField(
                order,
                "createdAt",
                Instant.parse("2026-11-24T10:00:00Z")
        );

        return order;
    }

    @Test
    void getOrdersShouldReturnOnlyUsersOrders() {

        // Arrange.
        Order order = createTestOrder(500L);

        when(orderRepository.findAllByUserIdOrderByCreatedAtDesc(1L))
                .thenReturn(List.of(order));

        // Act.
        List<OrderResponse> responses = orderService.getOrders(1L);

        // Assert.
        assertEquals(1, responses.size());
        assertEquals(500L, responses.get(0).orderId());
        assertEquals(
                OrderStatus.PENDING_PAYMENT,
                responses.get(0).status()
        );

        verify(orderRepository)
                .findAllByUserIdOrderByCreatedAtDesc(1L);
    }

    @Test
    void getOrdersShouldReturnEmptyListWhenUserHasNoOrders() {

        // Arrange.
        when(orderRepository.findAllByUserIdOrderByCreatedAtDesc(1L))
                .thenReturn(List.of());

        // Act.
        List<OrderResponse> responses = orderService.getOrders(1L);

        // Assert.
        assertNotNull(responses);
        assertTrue(responses.isEmpty());

        verify(orderRepository)
                .findAllByUserIdOrderByCreatedAtDesc(1L);
    }

    @Test
    void getOrderShouldReturnOrderBelongingToUser() {

        // Arrange.
        Order order = createTestOrder(500L);

        when(orderRepository.findByIdAndUserId(500L, 1L))
                .thenReturn(Optional.of(order));

        // Act.
        OrderResponse response = orderService.getOrder(500L, 1L);

        // Assert.
        assertNotNull(response);
        assertEquals(500L, response.orderId());
        assertEquals(
                OrderStatus.PENDING_PAYMENT,
                response.status()
        );

        verify(orderRepository).findByIdAndUserId(500L, 1L);
    }

    @Test
    void getOrderShouldRejectOrderNotBelongingToUser() {

        // Arrange.
        when(orderRepository.findByIdAndUserId(500L, 1L))
                .thenReturn(Optional.empty());

        // Act and Assert.
        jakarta.persistence.EntityNotFoundException exception =
                assertThrows(
                        jakarta.persistence.EntityNotFoundException.class,
                        () -> orderService.getOrder(500L, 1L)
                );

        assertEquals(
                "Order not found: 500",
                exception.getMessage()
        );

        verify(orderRepository).findByIdAndUserId(500L, 1L);
    }
}
