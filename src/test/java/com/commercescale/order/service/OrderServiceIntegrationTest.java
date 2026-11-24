
package com.commercescale.order.service;

import com.commercescale.cart.service.CartService;
import com.commercescale.catalog.entity.Product;
import com.commercescale.catalog.repository.ProductRepository;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.repository.UserRepository;
import com.commercescale.inventory.entity.Inventory;
import com.commercescale.inventory.repository.InventoryRepository;
import com.commercescale.inventory.repository.ReservationRepository;
import com.commercescale.order.dto.OrderResponse;
import com.commercescale.order.entity.Order;
import com.commercescale.order.repository.OrderRepository;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Testcontainers
class OrderServiceIntegrationTest {

    private static final AtomicInteger COUNTER =
            new AtomicInteger();

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17")
                    .withDatabaseName("commercescale_order_test")
                    .withUsername("test_user")
                    .withPassword("test_password");

    @DynamicPropertySource
    static void configureProperties(
            DynamicPropertyRegistry registry
    ) {
        registry.add(
                "spring.datasource.url",
                POSTGRES::getJdbcUrl
        );

        registry.add(
                "spring.datasource.username",
                POSTGRES::getUsername
        );

        registry.add(
                "spring.datasource.password",
                POSTGRES::getPassword
        );

        registry.add(
                "app.jwt.secret",
                () -> Base64.getEncoder().encodeToString(
                        "01234567890123456789012345678901"
                                .getBytes(StandardCharsets.UTF_8)
                )
        );
    }

    @Autowired
    private OrderService orderService;

    @Autowired
    private CartService cartService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private InventoryRepository inventoryRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Test
    void checkoutShouldPersistOrderReserveInventoryAndClearCart() {

        // Arrange
        User user = createUser();

        Product product = createProduct();

        Inventory inventory = createInventory(product, 10);

        cartService.addItem(user.getId(), product.getId(), 2);

        // Act
        OrderResponse response =
                orderService.checkout(user.getId());

        // Assert: order was created.
        assertNotNull(response.orderId());
        assertEquals(1, response.items().size());

        assertEquals(
                new BigDecimal("200.00"),
                response.totalAmount()
        );

        // Assert: order and order item were persisted.
        Order persistedOrder = orderRepository
                .findById(response.orderId())
                .orElseThrow();

        assertEquals(user.getId(), persistedOrder.getUser().getId());

        OrderResponse retrievedOrder =
                orderService.getOrder(
                        response.orderId(),
                        user.getId()
                );

        assertEquals(1, retrievedOrder.items().size());
        assertEquals(2, retrievedOrder.items().get(0).quantity());

        // Assert: inventory moved from available to reserved.
        Inventory updatedInventory = inventoryRepository
                .findByProductId(product.getId())
                .orElseThrow();

        assertEquals(8, updatedInventory.getAvailableQuantity());
        assertEquals(2, updatedInventory.getReservedQuantity());

        // Assert: reservation was persisted.
        assertEquals(
                1,
                reservationRepository
                        .findAllByInventoryId(inventory.getId())
                        .size()
        );

        // Assert: cart was cleared in the database.
        assertTrue(cartService.getCart(user.getId()).isEmpty());
    }

    @Test
    void checkoutShouldRollbackAllChangesWhenLaterReservationFails() {

        // Arrange
        User user = createUser();

        Product firstProduct = createProduct();
        Product secondProduct = createProduct();

        Inventory firstInventory =
                createInventory(firstProduct, 10);

        Inventory secondInventory =
                createInventory(secondProduct, 0);

        cartService.addItem(
                user.getId(),
                firstProduct.getId(),
                2
        );

        cartService.addItem(
                user.getId(),
                secondProduct.getId(),
                2
        );

        long ordersBefore = orderRepository.count();

        // Act
        assertThrows(
                IllegalArgumentException.class,
                () -> orderService.checkout(user.getId())
        );

        // Assert: no order was persisted.
        assertEquals(ordersBefore, orderRepository.count());

        // Assert: the first reservation was rolled back.
        Inventory firstInventoryAfter = inventoryRepository
                .findByProductId(firstProduct.getId())
                .orElseThrow();

        assertEquals(
                10,
                firstInventoryAfter.getAvailableQuantity()
        );

        assertEquals(
                0,
                firstInventoryAfter.getReservedQuantity()
        );

        assertTrue(
                reservationRepository
                        .findAllByInventoryId(firstInventory.getId())
                        .isEmpty()
        );

        // Assert: the second product remains unchanged.
        Inventory secondInventoryAfter = inventoryRepository
                .findByProductId(secondProduct.getId())
                .orElseThrow();

        assertEquals(
                0,
                secondInventoryAfter.getAvailableQuantity()
        );

        assertEquals(
                0,
                secondInventoryAfter.getReservedQuantity()
        );

        assertTrue(
                reservationRepository
                        .findAllByInventoryId(secondInventory.getId())
                        .isEmpty()
        );

        // Assert: cart items remain available for retry.
        assertEquals(
                2,
                cartService.getCart(user.getId()).size()
        );
    }

    @Test
    void customerShouldNotRetrieveAnotherUsersOrder() {

        // Arrange
        User firstUser = createUser();
        User secondUser = createUser();

        Product product = createProduct();

        createInventory(product, 10);

        cartService.addItem(
                firstUser.getId(),
                product.getId(),
                1
        );

        OrderResponse response =
                orderService.checkout(firstUser.getId());

        // Act and Assert
        assertThrows(
                EntityNotFoundException.class,
                () -> orderService.getOrder(
                        response.orderId(),
                        secondUser.getId()
                )
        );
    }

    private User createUser() {

        int id = COUNTER.incrementAndGet();

        User user = new User(
                "order-integration-" + id + "@example.com",
                "test-password-hash"
        );

        return userRepository.saveAndFlush(user);
    }

    private Product createProduct() {

        int id = COUNTER.incrementAndGet();

        Product product = new Product(
                "Integration Product " + id,
                "Product used for order integration testing",
                "ORDER-TEST-" + id,
                new BigDecimal("100.00")
        );

        return productRepository.saveAndFlush(product);
    }

    private Inventory createInventory(
            Product product,
            int initialQuantity
    ) {
        Inventory inventory = new Inventory(
                product,
                initialQuantity
        );

        return inventoryRepository.saveAndFlush(inventory);
    }
}
