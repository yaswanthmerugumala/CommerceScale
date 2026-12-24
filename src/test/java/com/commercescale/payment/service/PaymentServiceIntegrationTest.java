package com.commercescale.payment.service;

import com.commercescale.cart.service.CartService;
import com.commercescale.catalog.entity.Product;
import com.commercescale.catalog.repository.ProductRepository;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.repository.UserRepository;
import com.commercescale.inventory.entity.Inventory;
import com.commercescale.inventory.entity.Reservation;
import com.commercescale.inventory.repository.InventoryRepository;
import com.commercescale.inventory.repository.ReservationRepository;
import com.commercescale.order.dto.OrderResponse;
import com.commercescale.order.entity.Order;
import com.commercescale.order.entity.OrderStatus;
import com.commercescale.order.repository.OrderRepository;
import com.commercescale.order.service.OrderService;
import com.commercescale.outbox.entity.OutboxEvent;
import com.commercescale.outbox.repository.OutboxEventRepository;
import com.commercescale.payment.dto.PaymentResponse;
import com.commercescale.payment.entity.Payment;
import com.commercescale.payment.entity.PaymentStatus;
import com.commercescale.payment.repository.PaymentRepository;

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
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Testcontainers
class PaymentServiceIntegrationTest {

    private static final AtomicInteger COUNTER = new AtomicInteger();

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17")
                    .withDatabaseName("commercescale_payment_test")
                    .withUsername("test_user")
                    .withPassword("test_password");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);

        registry.add(
                "app.jwt.secret",
                () -> Base64.getEncoder().encodeToString(
                        "01234567890123456789012345678901"
                                .getBytes(StandardCharsets.UTF_8)
                )
        );
    }

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private PaymentAttemptService paymentAttemptService;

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
    private PaymentRepository paymentRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void successfulPaymentShouldConfirmOrderAndFulfillReservations() {

        User user = createUser();
        Product product = createProduct();
        Inventory inventory = createInventory(product, 10);

        cartService.addItem(user.getId(), product.getId(), 2);

        OrderResponse orderResponse = orderService.checkout(user.getId());

        Inventory inventoryAfterCheckout =
                inventoryRepository.findByProductId(product.getId())
                        .orElseThrow();

        assertEquals(8, inventoryAfterCheckout.getAvailableQuantity());
        assertEquals(2, inventoryAfterCheckout.getReservedQuantity());

        assertReservedInventoryMatchesReservations(inventory.getId());

        PaymentResponse paymentResponse = paymentService.processPayment(
                orderResponse.orderId(),
                user.getId(),
                "payment-success-key-" + COUNTER.get()
        );

        assertNotNull(paymentResponse.paymentId());
        assertEquals(PaymentStatus.SUCCESS, paymentResponse.status());
        assertNotNull(paymentResponse.providerReference());
        assertNull(paymentResponse.failureReason());

        Payment persistedPayment =
                paymentRepository.findById(paymentResponse.paymentId())
                        .orElseThrow();

        assertEquals(PaymentStatus.SUCCESS, persistedPayment.getStatus());

        Order persistedOrder =
                orderRepository.findById(orderResponse.orderId())
                        .orElseThrow();

        assertEquals(OrderStatus.CONFIRMED, persistedOrder.getStatus());

        Inventory updatedInventory =
                inventoryRepository.findByProductId(product.getId())
                        .orElseThrow();

        assertEquals(8, updatedInventory.getAvailableQuantity());
        assertEquals(0, updatedInventory.getReservedQuantity());

        List<Reservation> reservations =
                reservationRepository.findAllByInventoryId(inventory.getId());

        assertEquals(1, reservations.size());
        assertEquals(
                Reservation.Status.FULFILLED,
                reservations.get(0).getStatus()
        );

        assertReservedInventoryMatchesReservations(inventory.getId());

        List<OutboxEvent> paymentEvents =
                findPaymentEvents(paymentResponse.paymentId());

        assertEquals(1, paymentEvents.size());

        OutboxEvent event = paymentEvents.get(0);

        assertEquals("PAYMENT", event.getAggregateType());
        assertEquals(paymentResponse.paymentId(), event.getAggregateId());
        assertEquals("PAYMENT_SUCCEEDED", event.getEventType());
        assertEquals(
                paymentResponse.paymentId().longValue(),
                event.getPayload().get("paymentId").asLong()
        );
        assertEquals(
                orderResponse.orderId().longValue(),
                event.getPayload().get("orderId").asLong()
        );
        assertEquals(
                user.getId().longValue(),
                event.getPayload().get("userId").asLong()
        );
        assertEquals(
                "SUCCESS",
                event.getPayload().get("status").asString()
        );
    }

    @Test
    void repeatedPaymentRequestShouldReturnExistingPaymentWithoutDuplicateEvent() {

        User user = createUser();
        Product product = createProduct();
        Inventory inventory = createInventory(product, 10);

        cartService.addItem(user.getId(), product.getId(), 1);

        OrderResponse orderResponse = orderService.checkout(user.getId());

        String idempotencyKey =
                "payment-idempotency-key-" + COUNTER.get();

        PaymentResponse firstResponse = paymentService.processPayment(
                orderResponse.orderId(),
                user.getId(),
                idempotencyKey
        );

        PaymentResponse secondResponse = paymentService.processPayment(
                orderResponse.orderId(),
                user.getId(),
                idempotencyKey
        );

        assertEquals(firstResponse.paymentId(), secondResponse.paymentId());
        assertEquals(firstResponse.orderId(), secondResponse.orderId());
        assertEquals(firstResponse.status(), secondResponse.status());

        assertTrue(
                paymentRepository.findByOrderId(orderResponse.orderId()).isPresent()
        );

        assertReservedInventoryMatchesReservations(inventory.getId());

        List<OutboxEvent> paymentEvents =
                findPaymentEvents(firstResponse.paymentId());

        assertEquals(1, paymentEvents.size());
        assertEquals(
                "PAYMENT_SUCCEEDED",
                paymentEvents.get(0).getEventType()
        );
        assertEquals(
                firstResponse.paymentId(),
                paymentEvents.get(0).getAggregateId()
        );
    }

    @Test
    void concurrentPaymentAttemptsWithDifferentKeysShouldCreateOnlyOnePayment()
            throws Exception {

        User user = createUser();
        Product product = createProduct();
        Inventory inventory = createInventory(product, 10);

        cartService.addItem(user.getId(), product.getId(), 2);

        OrderResponse orderResponse = orderService.checkout(user.getId());

        String keySuffix = String.valueOf(COUNTER.incrementAndGet());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<PaymentAttemptService.PaymentAttempt> first =
                    executor.submit(() -> {
                        ready.countDown();

                        if (!start.await(10, TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "Timed out waiting to start first request"
                            );
                        }

                        return paymentAttemptService.initiatePayment(
                                orderResponse.orderId(),
                                user.getId(),
                                "concurrent-payment-key-A-" + keySuffix
                        );
                    });

            Future<PaymentAttemptService.PaymentAttempt> second =
                    executor.submit(() -> {
                        ready.countDown();

                        if (!start.await(10, TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "Timed out waiting to start second request"
                            );
                        }

                        return paymentAttemptService.initiatePayment(
                                orderResponse.orderId(),
                                user.getId(),
                                "concurrent-payment-key-B-" + keySuffix
                        );
                    });

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();

            int successfulAttempts = 0;
            int rejectedAttempts = 0;

            for (Future<PaymentAttemptService.PaymentAttempt> future
                    : List.of(first, second)) {

                try {
                    PaymentAttemptService.PaymentAttempt result =
                            future.get(30, TimeUnit.SECONDS);

                    assertTrue(result.shouldCallProvider());
                    successfulAttempts++;

                } catch (ExecutionException exception) {
                    assertInstanceOf(
                            IllegalStateException.class,
                            exception.getCause()
                    );

                    assertEquals(
                            "A payment has already been initiated for this order",
                            exception.getCause().getMessage()
                    );

                    rejectedAttempts++;
                }
            }

            assertEquals(1, successfulAttempts);
            assertEquals(1, rejectedAttempts);

            Payment persistedPayment =
                    paymentRepository.findByOrderId(orderResponse.orderId())
                            .orElseThrow();

            assertEquals(PaymentStatus.PENDING, persistedPayment.getStatus());

            Inventory updatedInventory =
                    inventoryRepository.findByProductId(product.getId())
                            .orElseThrow();

            assertEquals(8, updatedInventory.getAvailableQuantity());
            assertEquals(2, updatedInventory.getReservedQuantity());

            List<Reservation> reservations =
                    reservationRepository.findAllByInventoryId(inventory.getId());

            assertEquals(1, reservations.size());
            assertEquals(
                    Reservation.Status.PAYMENT_PENDING,
                    reservations.get(0).getStatus()
            );

            assertReservedInventoryMatchesReservations(inventory.getId());

        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void outboxInsertFailureShouldKeepPaymentPendingAndReservationsProtected() {

        User user = createUser();
        Product product = createProduct();
        Inventory inventory = createInventory(product, 10);

        cartService.addItem(user.getId(), product.getId(), 2);

        OrderResponse orderResponse = orderService.checkout(user.getId());

        jdbcTemplate.execute("""
            ALTER TABLE outbox_events
            ADD CONSTRAINT chk_test_reject_payment_event
            CHECK (
                event_type <> 'PAYMENT_SUCCEEDED'
                OR payload->>'orderId' IS DISTINCT FROM '%s'
            )
            """.formatted(orderResponse.orderId()));

        PaymentResponse response;

        try {
            response = paymentService.processPayment(
                    orderResponse.orderId(),
                    user.getId(),
                    "payment-rollback-key-" + COUNTER.get()
            );
        } finally {
            jdbcTemplate.execute("""
                ALTER TABLE outbox_events
                DROP CONSTRAINT IF EXISTS chk_test_reject_payment_event
                """);
        }

        assertNotNull(response.paymentId());
        assertEquals(PaymentStatus.PENDING, response.status());

        Payment persistedPayment =
                paymentRepository.findById(response.paymentId())
                        .orElseThrow();

        assertEquals(PaymentStatus.PENDING, persistedPayment.getStatus());

        Order persistedOrder =
                orderRepository.findById(orderResponse.orderId())
                        .orElseThrow();

        assertEquals(
                OrderStatus.PENDING_PAYMENT,
                persistedOrder.getStatus()
        );

        Inventory persistedInventory =
                inventoryRepository.findByProductId(product.getId())
                        .orElseThrow();

        assertEquals(8, persistedInventory.getAvailableQuantity());
        assertEquals(2, persistedInventory.getReservedQuantity());

        List<Reservation> reservations =
                reservationRepository.findAllByInventoryId(inventory.getId());

        assertEquals(1, reservations.size());
        assertEquals(
                Reservation.Status.PAYMENT_PENDING,
                reservations.get(0).getStatus()
        );

        assertReservedInventoryMatchesReservations(inventory.getId());

        assertTrue(
                outboxEventRepository.findAll().stream()
                        .noneMatch(event ->
                                "PAYMENT".equals(event.getAggregateType())
                                        && event.getPayload().has("orderId")
                                        && event.getPayload().get("orderId").asLong()
                                        == orderResponse.orderId()
                        )
        );
    }

    @Test
    void customerShouldNotPayAnotherUsersOrder() {

        User owner = createUser();
        User anotherUser = createUser();

        Product product = createProduct();
        createInventory(product, 10);

        cartService.addItem(owner.getId(), product.getId(), 1);

        OrderResponse orderResponse = orderService.checkout(owner.getId());

        assertThrows(
                jakarta.persistence.EntityNotFoundException.class,
                () -> paymentService.processPayment(
                        orderResponse.orderId(),
                        anotherUser.getId(),
                        "unauthorized-payment-key-" + COUNTER.get()
                )
        );

        assertTrue(
                paymentRepository.findByOrderId(orderResponse.orderId()).isEmpty()
        );

        Order persistedOrder =
                orderRepository.findById(orderResponse.orderId())
                        .orElseThrow();

        assertEquals(OrderStatus.PENDING_PAYMENT, persistedOrder.getStatus());
    }

    private void assertReservedInventoryMatchesReservations(
            Long inventoryId
    ) {
        Integer reservedQuantity = jdbcTemplate.queryForObject(
                """
                SELECT reserved_quantity
                FROM inventory
                WHERE id = ?
                """,
                Integer.class,
                inventoryId
        );

        Integer reservationTotal = jdbcTemplate.queryForObject(
                """
                SELECT COALESCE(SUM(quantity), 0)
                FROM reservations
                WHERE inventory_id = ?
                  AND status IN ('ACTIVE', 'PAYMENT_PENDING')
                """,
                Integer.class,
                inventoryId
        );

        assertNotNull(reservedQuantity);
        assertNotNull(reservationTotal);

        assertEquals(
                reservationTotal,
                reservedQuantity,
                "Inventory reserved quantity must match stock-consuming reservations"
        );
    }

    private List<OutboxEvent> findPaymentEvents(Long paymentId) {
        return outboxEventRepository.findAll().stream()
                .filter(event ->
                        "PAYMENT".equals(event.getAggregateType())
                                && paymentId.equals(event.getAggregateId())
                )
                .toList();
    }

    private User createUser() {

        int id = COUNTER.incrementAndGet();

        User user = new User(
                "payment-test-" + id + "@example.com",
                "test-password-hash"
        );

        return userRepository.saveAndFlush(user);
    }

    private Product createProduct() {

        int id = COUNTER.incrementAndGet();

        Product product = new Product(
                "Payment Test Product " + id,
                "Product used for payment integration testing",
                "PAYMENT-TEST-" + id,
                new BigDecimal("100.00")
        );

        return productRepository.saveAndFlush(product);
    }

    private Inventory createInventory(
            Product product,
            int initialQuantity
    ) {

        Inventory inventory = new Inventory(product, initialQuantity);

        return inventoryRepository.saveAndFlush(inventory);
    }
}