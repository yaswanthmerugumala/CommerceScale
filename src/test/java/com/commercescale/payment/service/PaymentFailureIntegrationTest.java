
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "app.payment.simulate-failure=true"
})
@Testcontainers
class PaymentFailureIntegrationTest {

    private static final AtomicInteger COUNTER =
            new AtomicInteger();

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17")
                    .withDatabaseName("commercescale_payment_failure_test")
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
    private PaymentService paymentService;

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
    void failedPaymentShouldCancelOrderAndReleaseInventory() {

        User user = createUser();
        Product product = createProduct();
        Inventory inventory = createInventory(product, 10);

        cartService.addItem(
                user.getId(),
                product.getId(),
                2
        );

        OrderResponse orderResponse =
                orderService.checkout(user.getId());

        Inventory inventoryAfterCheckout =
                inventoryRepository.findByProductId(product.getId())
                        .orElseThrow();

        assertEquals(8, inventoryAfterCheckout.getAvailableQuantity());
        assertEquals(2, inventoryAfterCheckout.getReservedQuantity());

        PaymentResponse paymentResponse =
                paymentService.processPayment(
                        orderResponse.orderId(),
                        user.getId(),
                        "payment-failure-key-" + COUNTER.get()
                );

        assertNotNull(paymentResponse.paymentId());
        assertEquals(PaymentStatus.FAILED, paymentResponse.status());
        assertNull(paymentResponse.providerReference());
        assertEquals(
                "Simulated payment failure",
                paymentResponse.failureReason()
        );

        Payment persistedPayment =
                paymentRepository.findById(paymentResponse.paymentId())
                        .orElseThrow();

        assertEquals(PaymentStatus.FAILED, persistedPayment.getStatus());
        assertEquals(
                "Simulated payment failure",
                persistedPayment.getFailureReason()
        );

        Order persistedOrder =
                orderRepository.findById(orderResponse.orderId())
                        .orElseThrow();

        assertEquals(OrderStatus.CANCELLED, persistedOrder.getStatus());

        Inventory updatedInventory =
                inventoryRepository.findByProductId(product.getId())
                        .orElseThrow();

        assertEquals(10, updatedInventory.getAvailableQuantity());
        assertEquals(0, updatedInventory.getReservedQuantity());

        List<Reservation> reservations =
                reservationRepository.findAllByInventoryId(inventory.getId());

        assertEquals(1, reservations.size());
        assertEquals(
                Reservation.Status.RELEASED,
                reservations.get(0).getStatus()
        );

        List<OutboxEvent> paymentEvents =
                outboxEventRepository.findAll().stream()
                        .filter(event ->
                                "PAYMENT".equals(event.getAggregateType())
                                        && paymentResponse.paymentId()
                                        .equals(event.getAggregateId())
                        )
                        .toList();

        assertEquals(1, paymentEvents.size());

        OutboxEvent event = paymentEvents.get(0);

        assertEquals("PAYMENT_FAILED", event.getEventType());
        assertEquals(paymentResponse.paymentId(), event.getAggregateId());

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
                "FAILED",
                event.getPayload().get("status").asString()
        );
        assertEquals(
                "Simulated payment failure",
                event.getPayload().get("failureReason").asString()
        );
    }

    private User createUser() {
        int id = COUNTER.incrementAndGet();

        User user = new User(
                "payment-failure-" + id + "@example.com",
                "test-password-hash"
        );

        return userRepository.saveAndFlush(user);
    }

    private Product createProduct() {
        int id = COUNTER.incrementAndGet();

        Product product = new Product(
                "Payment Failure Product " + id,
                "Product used for payment failure integration testing",
                "PAYMENT-FAILURE-TEST-" + id,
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
