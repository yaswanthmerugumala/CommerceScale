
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
import com.commercescale.outbox.repository.OutboxEventRepository;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void checkoutShouldPersistOrderReserveInventoryAndClearCart() {

        User user = createUser();
        Product product = createProduct();
        Inventory inventory = createInventory(product, 10);

        cartService.addItem(user.getId(), product.getId(), 2);

        OrderResponse response =
                orderService.checkout(user.getId());

        assertNotNull(response.orderId());
        assertEquals(1, response.items().size());
        assertEquals(
                new BigDecimal("200.00"),
                response.totalAmount()
        );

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

        Inventory updatedInventory = inventoryRepository
                .findByProductId(product.getId())
                .orElseThrow();

        assertEquals(8, updatedInventory.getAvailableQuantity());
        assertEquals(2, updatedInventory.getReservedQuantity());

        assertEquals(
                1,
                reservationRepository
                        .findAllByInventoryId(inventory.getId())
                        .size()
        );

        assertTrue(cartService.getCart(user.getId()).isEmpty());
    }

    @Test
    void checkoutShouldRollbackAllChangesWhenLaterReservationFails() {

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

        assertThrows(
                IllegalArgumentException.class,
                () -> orderService.checkout(user.getId())
        );

        assertEquals(ordersBefore, orderRepository.count());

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

        assertEquals(
                2,
                cartService.getCart(user.getId()).size()
        );
    }

    @Test
    void checkoutShouldRollbackAllChangesWhenOutboxEventInsertFails() {

        User user = createUser();
        Product product = createProduct();
        Inventory inventory = createInventory(product, 10);

        cartService.addItem(user.getId(), product.getId(), 2);

        long ordersBefore = orderRepository.count();
        long reservationsBefore = reservationRepository.count();
        long outboxEventsBefore = outboxEventRepository.count();

        jdbcTemplate.execute("""
                ALTER TABLE outbox_events
                ADD CONSTRAINT chk_test_reject_order_created
                CHECK (
                    event_type <> 'ORDER_CREATED'
                    OR payload->>'userId' IS DISTINCT FROM '%s'
                )
                """.formatted(user.getId()));

        try {
            assertThrows(
                    RuntimeException.class,
                    () -> orderService.checkout(user.getId())
            );
        } finally {
            jdbcTemplate.execute("""
                    ALTER TABLE outbox_events
                    DROP CONSTRAINT chk_test_reject_order_created
                    """);
        }

        // The order transaction must have rolled back.
        assertEquals(ordersBefore, orderRepository.count());

        // The inventory reservation must have rolled back.
        Inventory inventoryAfter = inventoryRepository
                .findByProductId(product.getId())
                .orElseThrow();

        assertEquals(10, inventoryAfter.getAvailableQuantity());
        assertEquals(0, inventoryAfter.getReservedQuantity());

        assertEquals(
                reservationsBefore,
                reservationRepository.count()
        );

        assertTrue(
                reservationRepository
                        .findAllByInventoryId(inventory.getId())
                        .isEmpty()
        );

        // The failed outbox event must not remain.
        assertEquals(
                outboxEventsBefore,
                outboxEventRepository.count()
        );

        // The cart must remain available for retry.
        assertEquals(
                1,
                cartService.getCart(user.getId()).size()
        );
    }

    @Test
    void concurrentCheckoutShouldCreateOnlyOneOrderAndReservation()
            throws Exception {

        User user = createUser();
        Product product = createProduct();
        Inventory inventory = createInventory(product, 10);

        cartService.addItem(user.getId(), product.getId(), 2);

        long ordersBefore = orderRepository.count();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<Boolean> firstCheckout = executor.submit(() -> {
                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Checkout start signal timed out"
                    );
                }

                try {
                    orderService.checkout(user.getId());
                    return true;
                } catch (IllegalArgumentException exception) {
                    return false;
                }
            });

            Future<Boolean> secondCheckout = executor.submit(() -> {
                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Checkout start signal timed out"
                    );
                }

                try {
                    orderService.checkout(user.getId());
                    return true;
                } catch (IllegalArgumentException exception) {
                    return false;
                }
            });

            assertTrue(
                    ready.await(10, TimeUnit.SECONDS),
                    "Both checkout threads should become ready"
            );

            start.countDown();

            boolean firstSucceeded =
                    firstCheckout.get(30, TimeUnit.SECONDS);

            boolean secondSucceeded =
                    secondCheckout.get(30, TimeUnit.SECONDS);

            assertEquals(
                    1,
                    (firstSucceeded ? 1 : 0)
                            + (secondSucceeded ? 1 : 0),
                    "Exactly one checkout should succeed"
            );

        } finally {
            start.countDown();
            executor.shutdownNow();
        }

        // Only one order should have been created.
        assertEquals(
                ordersBefore + 1,
                orderRepository.count()
        );

        // Inventory must be reserved exactly once.
        Inventory updatedInventory = inventoryRepository
                .findByProductId(product.getId())
                .orElseThrow();

        assertEquals(8, updatedInventory.getAvailableQuantity());
        assertEquals(2, updatedInventory.getReservedQuantity());

        // Exactly one reservation should exist.
        assertEquals(
                1,
                reservationRepository
                        .findAllByInventoryId(inventory.getId())
                        .size()
        );

        // The cart should have been cleared.
        assertTrue(cartService.getCart(user.getId()).isEmpty());
    }

    @Test
    void concurrentFirstCartItemsShouldCreateOnlyOneCart()
            throws Exception {

        User user = createUser();
        Product firstProduct = createProduct();
        Product secondProduct = createProduct();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<?> firstAdd = executor.submit(() -> {
                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "First cart addition timed out"
                    );
                }

                cartService.addItem(
                        user.getId(),
                        firstProduct.getId(),
                        2
                );

                return null;
            });

            Future<?> secondAdd = executor.submit(() -> {
                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Second cart addition timed out"
                    );
                }

                cartService.addItem(
                        user.getId(),
                        secondProduct.getId(),
                        3
                );

                return null;
            });

            assertTrue(
                    ready.await(10, TimeUnit.SECONDS),
                    "Both cart additions should become ready"
            );

            start.countDown();

            firstAdd.get(30, TimeUnit.SECONDS);
            secondAdd.get(30, TimeUnit.SECONDS);

        } finally {
            start.countDown();
            executor.shutdownNow();
        }

        // Both products must exist in the same cart.
        assertEquals(2, cartService.getCart(user.getId()).size());

        // The database must contain exactly one cart for this user.
        Integer cartCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM carts WHERE user_id = ?",
                Integer.class,
                user.getId()
        );

        assertEquals(1, cartCount);

        // Both cart items must be persisted.
        Integer itemCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM cart_items ci
                JOIN carts c ON c.id = ci.cart_id
                WHERE c.user_id = ?
                """,
                Integer.class,
                user.getId()
        );

        assertEquals(2, itemCount);
    }

    @Test
    void customerShouldNotRetrieveAnotherUsersOrder() {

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

    @Test
    void concurrentCartUpdateAndCheckoutShouldPreserveConsistentQuantity()
            throws Exception {

        User user = createUser();
        Product product = createProduct();
        Inventory inventory = createInventory(product, 10);

        cartService.addItem(user.getId(), product.getId(), 2);

        long ordersBefore = orderRepository.count();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        Future<Integer> updateFuture;
        Future<OrderResponse> checkoutFuture;

        try {
            updateFuture = executor.submit(() -> {
                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Update start signal timed out"
                    );
                }

                try {
                    var response = cartService.updateItem(
                            user.getId(),
                            product.getId(),
                            5
                    );

                    return response.get(0).quantity();

                } catch (EntityNotFoundException exception) {
                    // Checkout committed first and removed the cart item.
                    return -1;
                }
            });

            checkoutFuture = executor.submit(() -> {
                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Checkout start signal timed out"
                    );
                }

                return orderService.checkout(user.getId());
            });

            assertTrue(
                    ready.await(10, TimeUnit.SECONDS),
                    "Both operations should become ready"
            );

            start.countDown();

            int updateResult = updateFuture.get(30, TimeUnit.SECONDS);
            OrderResponse checkoutResponse =
                    checkoutFuture.get(30, TimeUnit.SECONDS);

            assertTrue(
                    updateResult == 5 || updateResult == -1,
                    "Update must either succeed or find the item removed"
            );

            assertEquals(1, checkoutResponse.items().size());

            int orderedQuantity =
                    checkoutResponse.items().get(0).quantity();

            if (updateResult == 5) {
                assertEquals(
                        5,
                        orderedQuantity,
                        "Checkout must see the committed cart update"
                );
            } else {
                assertEquals(
                        2,
                        orderedQuantity,
                        "Checkout must preserve the original quantity"
                );
            }

        } finally {
            start.countDown();
            executor.shutdownNow();
        }

        // Exactly one order should have been created.
        assertEquals(
                ordersBefore + 1,
                orderRepository.count()
        );

        OrderResponse persistedOrder = orderService.getOrder(
                checkoutFuture.get(30, TimeUnit.SECONDS).orderId(),
                user.getId()
        );

        int finalQuantity = persistedOrder.items().get(0).quantity();

        // Inventory must agree with the order quantity.
        Inventory updatedInventory = inventoryRepository
                .findByProductId(product.getId())
                .orElseThrow();

        assertEquals(
                10 - finalQuantity,
                updatedInventory.getAvailableQuantity()
        );

        assertEquals(
                finalQuantity,
                updatedInventory.getReservedQuantity()
        );

        assertEquals(
                1,
                reservationRepository
                        .findAllByInventoryId(inventory.getId())
                        .size()
        );

        assertTrue(cartService.getCart(user.getId()).isEmpty());
    }
}
