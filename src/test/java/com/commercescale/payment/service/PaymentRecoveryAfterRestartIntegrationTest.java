
package com.commercescale.payment.service;

import com.commercescale.CommercescaleApplication;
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
import com.commercescale.payment.dto.PaymentResponse;
import com.commercescale.payment.entity.Payment;
import com.commercescale.payment.entity.PaymentStatus;
import com.commercescale.payment.provider.PaymentProvider;
import com.commercescale.payment.provider.SimulatedProviderTransaction;
import com.commercescale.payment.provider.SimulatedProviderTransactionRepository;
import com.commercescale.payment.repository.PaymentRepository;

import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class PaymentRecoveryAfterRestartIntegrationTest {

    private static final AtomicInteger COUNTER = new AtomicInteger();

    private static final String JWT_SECRET =
            Base64.getEncoder().encodeToString(
                    "01234567890123456789012345678901"
                            .getBytes(StandardCharsets.UTF_8)
            );

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17")
                    .withDatabaseName("commercescale_restart_test")
                    .withUsername("test_user")
                    .withPassword("test_password");

    @Test
    void approvedPaymentShouldRecoverAfterApplicationRestart()
            throws Exception {

        Long paymentId;
        Long orderId;
        Long inventoryId;
        String idempotencyKey;
        String providerReference;

        // ---------------------------------------------------------
        // FIRST APPLICATION INSTANCE
        // ---------------------------------------------------------

        try (ConfigurableApplicationContext firstContext =
                     startApplication()) {

            UserRepository users =
                    firstContext.getBean(UserRepository.class);

            ProductRepository products =
                    firstContext.getBean(ProductRepository.class);

            InventoryRepository inventories =
                    firstContext.getBean(InventoryRepository.class);

            CartService cartService =
                    firstContext.getBean(CartService.class);

            OrderService orderService =
                    firstContext.getBean(OrderService.class);

            PaymentService paymentService =
                    firstContext.getBean(PaymentService.class);

            PaymentRepository payments =
                    firstContext.getBean(PaymentRepository.class);

            SimulatedProviderTransactionRepository providerTransactions =
                    firstContext.getBean(
                            SimulatedProviderTransactionRepository.class
                    );

            JdbcTemplate jdbc =
                    firstContext.getBean(JdbcTemplate.class);

            int testId = COUNTER.incrementAndGet();

            User user = users.saveAndFlush(
                    new User(
                            "restart-test-" + testId + "@example.com",
                            "test-password-hash"
                    )
            );

            Product product = products.saveAndFlush(
                    new Product(
                            "Restart Test Product " + testId,
                            "Product used for payment restart testing",
                            "RESTART-TEST-" + testId,
                            new BigDecimal("100.00")
                    )
            );

            Inventory inventory = inventories.saveAndFlush(
                    new Inventory(product, 10)
            );

            inventoryId = inventory.getId();

            cartService.addItem(
                    user.getId(),
                    product.getId(),
                    2
            );

            OrderResponse orderResponse =
                    orderService.checkout(user.getId());

            orderId = orderResponse.orderId();

            idempotencyKey = "restart-payment-key-" + testId;

            // Force internal payment finalization to fail.
            // The simulated provider transaction commits separately.
            jdbc.execute("""
                ALTER TABLE outbox_events
                ADD CONSTRAINT chk_restart_test_reject_payment
                CHECK (
                    event_type <> 'PAYMENT_SUCCEEDED'
                    OR payload->>'orderId' IS DISTINCT FROM '%s'
                )
                """.formatted(orderId));

            PaymentResponse response;

            try {
                response = paymentService.processPayment(
                        orderId,
                        user.getId(),
                        idempotencyKey
                );
            } finally {
                jdbc.execute("""
                    ALTER TABLE outbox_events
                    DROP CONSTRAINT IF EXISTS
                    chk_restart_test_reject_payment
                    """);
            }

            assertEquals(PaymentStatus.PENDING, response.status());
            assertNotNull(response.paymentId());

            paymentId = response.paymentId();

            Payment pendingPayment =
                    payments.findById(paymentId).orElseThrow();

            assertEquals(
                    PaymentStatus.PENDING,
                    pendingPayment.getStatus()
            );

            SimulatedProviderTransaction providerTransaction =
                    providerTransactions.findByIdempotencyKey(
                            idempotencyKey
                    ).orElseThrow();

            assertEquals(
                    PaymentProvider.PaymentResult.Outcome.APPROVED,
                    providerTransaction.getOutcome()
            );

            providerReference =
                    providerTransaction.getProviderReference();

            assertNotNull(providerReference);

            // Make the payment immediately eligible for reconciliation.
            jdbc.update("""
                UPDATE payments
                SET next_reconciliation_at =
                    CURRENT_TIMESTAMP - INTERVAL '1 second'
                WHERE id = ?
                """, paymentId);

            // ---------------------------------------------------------
            // CONCURRENT CLAIM AND FENCING TESTS
            // ---------------------------------------------------------

            try (ConfigurableApplicationContext secondInstance =
                         startApplication()) {

                PaymentReconciliationClaimService firstClaimService =
                        firstContext.getBean(
                                PaymentReconciliationClaimService.class
                        );

                PaymentReconciliationClaimService secondClaimService =
                        secondInstance.getBean(
                                PaymentReconciliationClaimService.class
                        );

                ExecutorService executor =
                        Executors.newFixedThreadPool(2);

                CountDownLatch startGate = new CountDownLatch(1);

                try {
                    Future<List<ClaimedPayment>> firstResult =
                            executor.submit(() -> {
                                awaitStartGate(startGate);
                                return firstClaimService.claimDuePayments();
                            });

                    Future<List<ClaimedPayment>> secondResult =
                            executor.submit(() -> {
                                awaitStartGate(startGate);
                                return secondClaimService.claimDuePayments();
                            });

                    startGate.countDown();

                    List<ClaimedPayment> firstClaims =
                            firstResult.get(30, TimeUnit.SECONDS);

                    List<ClaimedPayment> secondClaims =
                            secondResult.get(30, TimeUnit.SECONDS);

                    long firstInstanceClaims =
                            firstClaims.stream()
                                    .filter(c -> c.paymentId().equals(paymentId))
                                    .count();

                    long secondInstanceClaims =
                            secondClaims.stream()
                                    .filter(c -> c.paymentId().equals(paymentId))
                                    .count();

                    assertEquals(
                            1L,
                            firstInstanceClaims + secondInstanceClaims,
                            "Exactly one application instance must claim this payment"
                    );

                    // -------------------------------------------------
                    // EXPIRED LEASE RECOVERY
                    // -------------------------------------------------

                    List<ClaimedPayment> allClaims = new ArrayList<>();
                    allClaims.addAll(firstClaims);
                    allClaims.addAll(secondClaims);

                    ClaimedPayment originalClaim = allClaims.stream()
                            .filter(c -> c.paymentId().equals(paymentId))
                            .findFirst()
                            .orElseThrow();

                    // Simulate a crashed worker by expiring its lease.
                    jdbc.update("""
                        UPDATE payments
                        SET reconciliation_lease_until =
                            CURRENT_TIMESTAMP - INTERVAL '1 second'
                        WHERE id = ?
                        """, paymentId);

                    // Another instance should now reclaim the payment.
                    List<ClaimedPayment> reclaimedPayments =
                            secondClaimService.claimDuePayments();

                    ClaimedPayment reclaimedClaim =
                            reclaimedPayments.stream()
                                    .filter(c -> c.paymentId().equals(paymentId))
                                    .findFirst()
                                    .orElseThrow(
                                            () -> new AssertionError(
                                                    "Another instance should reclaim an expired lease"
                                            )
                                    );

                    assertNotEquals(
                            originalClaim.claimToken(),
                            reclaimedClaim.claimToken(),
                            "Reclaimed payment must receive a new claim token"
                    );

                    // -------------------------------------------------
                    // FENCING: OLD TOKEN MUST NOT FINALIZE
                    // -------------------------------------------------

                    PaymentFinalizationService finalizationService =
                            firstContext.getBean(
                                    PaymentFinalizationService.class
                            );

                    PaymentProvider.PaymentResult staleApprovedResult =
                            new PaymentProvider.PaymentResult(
                                    PaymentProvider.PaymentResult.Outcome.APPROVED,
                                    "STALE-TEST-REFERENCE",
                                    null
                            );

                    assertThrows(
                            IllegalStateException.class,
                            () -> finalizationService.finalizePayment(
                                    paymentId,
                                    originalClaim.claimToken(),
                                    staleApprovedResult
                            ),
                            "Old claim token must not finalize a reclaimed payment"
                    );

                    // -------------------------------------------------
                    // FENCING: OLD TOKEN MUST NOT SCHEDULE RETRY
                    // -------------------------------------------------

                    PaymentReconciliationRetryService retryService =
                            firstContext.getBean(
                                    PaymentReconciliationRetryService.class
                            );

                    boolean retryScheduled = retryService.scheduleRetry(
                            paymentId,
                            originalClaim.claimToken()
                    );

                    assertFalse(
                            retryScheduled,
                            "Old claim token must not schedule another retry"
                    );

                    // -------------------------------------------------
                    // NEW CLAIM MUST REMAIN UNCHANGED
                    // -------------------------------------------------

                    String persistedClaimToken = jdbc.queryForObject(
                            """
                            SELECT reconciliation_claim_token
                            FROM payments
                            WHERE id = ?
                            """,
                            String.class,
                            paymentId
                    );

                    assertEquals(
                            reclaimedClaim.claimToken(),
                            persistedClaimToken,
                            "Old worker must not overwrite the new claim"
                    );

                    assertEquals(
                            PaymentStatus.PENDING,
                            payments.findById(paymentId)
                                    .orElseThrow()
                                    .getStatus()
                    );

                    // -------------------------------------------------
                    // DETERMINISTIC POSTGRESQL SKIP LOCKED TEST
                    // -------------------------------------------------

                    // Clear the reclaimed claim so the payment is eligible.
                    jdbc.update("""
                        UPDATE payments
                        SET reconciliation_claim_token = NULL,
                            reconciliation_lease_until = NULL
                        WHERE id = ?
                        """, paymentId);

                    PlatformTransactionManager transactionManager =
                            firstContext.getBean(
                                    PlatformTransactionManager.class
                            );

                    TransactionTemplate transactionTemplate =
                            new TransactionTemplate(transactionManager);

                    // First instance holds the payment row lock.
                    // Second instance attempts to claim from a separate
                    // thread and transaction. It must skip the locked row.
                    List<ClaimedPayment> claimsWhileLocked =
                            transactionTemplate.execute(status -> {

                                jdbc.queryForObject(
                                        """
                                        SELECT id
                                        FROM payments
                                        WHERE id = ?
                                        FOR UPDATE
                                        """,
                                        Long.class,
                                        paymentId
                                );

                                Future<List<ClaimedPayment>> secondInstanceResult =
                                        executor.submit(
                                                secondClaimService::claimDuePayments
                                        );

                                try {
                                    return secondInstanceResult.get(
                                            30,
                                            TimeUnit.SECONDS
                                    );
                                } catch (Exception e) {
                                    throw new IllegalStateException(
                                            "Second instance failed while testing SKIP LOCKED",
                                            e
                                    );
                                }
                            });

                    assertNotNull(claimsWhileLocked);

                    assertTrue(
                            claimsWhileLocked.stream()
                                    .noneMatch(c -> c.paymentId().equals(paymentId)),
                            "Second instance must skip a payment locked by the first instance"
                    );

                    // First transaction has committed and released the lock.
                    // Second instance should now be able to claim the payment.
                    List<ClaimedPayment> claimsAfterLockReleased =
                            secondClaimService.claimDuePayments();

                    assertTrue(
                            claimsAfterLockReleased.stream()
                                    .anyMatch(c -> c.paymentId().equals(paymentId)),
                            "Payment should become claimable after the row lock is released"
                    );

                } finally {
                    executor.shutdownNow();
                }

                // Remove the test claim so restart recovery can proceed.
                jdbc.update("""
                    UPDATE payments
                    SET reconciliation_claim_token = NULL,
                        reconciliation_lease_until = NULL
                    WHERE id = ?
                    """, paymentId);
            }

            // Confirm the provider transaction still exists.
            assertEquals(
                    1,
                    jdbc.queryForObject(
                            """
                            SELECT COUNT(*)
                            FROM simulated_provider_transactions
                            WHERE idempotency_key = ?
                            """,
                            Integer.class,
                            idempotencyKey
                    )
            );
        }

        // FIRST APPLICATION CONTEXT IS NOW CLOSED.
        // PostgreSQL container and its persisted data remain alive.

        // ---------------------------------------------------------
        // SECOND APPLICATION INSTANCE - SIMULATED RESTART
        // ---------------------------------------------------------

        try (ConfigurableApplicationContext secondContext =
                     startApplication()) {

            PaymentRepository payments =
                    secondContext.getBean(PaymentRepository.class);

            OrderRepository orders =
                    secondContext.getBean(OrderRepository.class);

            InventoryRepository inventories =
                    secondContext.getBean(InventoryRepository.class);

            ReservationRepository reservations =
                    secondContext.getBean(ReservationRepository.class);

            SimulatedProviderTransactionRepository providerTransactions =
                    secondContext.getBean(
                            SimulatedProviderTransactionRepository.class
                    );

            PaymentReconciliationService reconciliationService =
                    secondContext.getBean(
                            PaymentReconciliationService.class
                    );

            JdbcTemplate jdbc =
                    secondContext.getBean(JdbcTemplate.class);

            // Confirm the provider result survived the application restart.
            SimulatedProviderTransaction persistedProviderTransaction =
                    providerTransactions.findByIdempotencyKey(
                            idempotencyKey
                    ).orElseThrow();

            assertEquals(
                    PaymentProvider.PaymentResult.Outcome.APPROVED,
                    persistedProviderTransaction.getOutcome()
            );

            assertEquals(
                    providerReference,
                    persistedProviderTransaction.getProviderReference()
            );

            // Run the actual reconciliation service in the fresh context.
            reconciliationService.reconcileStalePayments();

            // Internal payment must now be finalized.
            Payment recoveredPayment =
                    payments.findById(paymentId).orElseThrow();

            assertEquals(
                    PaymentStatus.SUCCESS,
                    recoveredPayment.getStatus()
            );

            assertEquals(
                    providerReference,
                    recoveredPayment.getProviderReference()
            );

            // Order must be confirmed.
            Order recoveredOrder =
                    orders.findById(orderId).orElseThrow();

            assertEquals(
                    OrderStatus.CONFIRMED,
                    recoveredOrder.getStatus()
            );

            // Inventory must have moved from reserved to fulfilled.
            Inventory recoveredInventory =
                    inventories.findById(inventoryId).orElseThrow();

            assertEquals(
                    8,
                    recoveredInventory.getAvailableQuantity()
            );

            assertEquals(
                    0,
                    recoveredInventory.getReservedQuantity()
            );

            List<Reservation> recoveredReservations =
                    reservations.findAllByInventoryId(inventoryId);

            assertEquals(1, recoveredReservations.size());

            assertEquals(
                    Reservation.Status.FULFILLED,
                    recoveredReservations.get(0).getStatus()
            );

            // Recovery must not create another provider transaction.
            assertEquals(
                    1,
                    jdbc.queryForObject(
                            """
                            SELECT COUNT(*)
                            FROM simulated_provider_transactions
                            WHERE idempotency_key = ?
                            """,
                            Integer.class,
                            idempotencyKey
                    )
            );

            // Payment reconciliation must leave no pending payment behind.
            assertEquals(
                    0,
                    jdbc.queryForObject(
                            """
                            SELECT COUNT(*)
                            FROM payments
                            WHERE id = ?
                              AND status = 'PENDING'
                            """,
                            Integer.class,
                            paymentId
                    )
            );
        }
    }

    private void awaitStartGate(CountDownLatch startGate) {
        try {
            startGate.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Interrupted while waiting to start concurrent claim",
                    e
            );
        }
    }

    private ConfigurableApplicationContext startApplication() {

        return new SpringApplicationBuilder(
                CommercescaleApplication.class
        )
                .web(WebApplicationType.SERVLET)
                .run(
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        "--app.jwt.secret=" + JWT_SECRET,
                        "--spring.kafka.listener.auto-startup=false",
                        "--app.payment.reconciliation.enabled=false",
                        "--app.outbox.publisher.enabled=false",
                        "--app.notification.processor.enabled=false",
                        "--server.port=0"
                );
    }
}
