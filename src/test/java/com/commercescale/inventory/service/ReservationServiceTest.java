
package com.commercescale.inventory.service;

import com.commercescale.catalog.entity.Product;
import com.commercescale.catalog.repository.ProductRepository;
import com.commercescale.inventory.dto.ReservationResponse;
import com.commercescale.inventory.entity.Inventory;
import com.commercescale.inventory.entity.Reservation;
import com.commercescale.inventory.repository.InventoryRepository;
import com.commercescale.inventory.repository.ReservationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Testcontainers
class ReservationServiceTest {

    @Container
    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17")
                    .withDatabaseName("commercescale_test")
                    .withUsername("test_user")
                    .withPassword("test_password");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);

        registry.add(
                "app.jwt.secret",
                () -> Base64.getEncoder().encodeToString(new byte[32])
        );
    }

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private ReservationExpirationService reservationExpirationService;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private InventoryRepository inventoryRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Test
    void concurrentReleaseOfSameReservation_shouldReleaseExactlyOnce()
            throws Exception {

        String sku = "TEST-" + UUID.randomUUID();

        Product product = productRepository.saveAndFlush(
                new Product(
                        "Reservation Test Product",
                        "Product for concurrent reservation testing",
                        sku,
                        new BigDecimal("100.00")
                )
        );

        inventoryRepository.saveAndFlush(new Inventory(product, 5));

        ReservationResponse createdReservation =
                reservationService.reserve(product.getId(), 2);

        Long reservationId = createdReservation.id();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<Boolean> first = executor.submit(() -> {
                ready.countDown();
                start.await();

                try {
                    reservationService.release(reservationId);
                    return true;
                } catch (InvalidReservationStateException exception) {
                    return false;
                }
            });

            Future<Boolean> second = executor.submit(() -> {
                ready.countDown();
                start.await();

                try {
                    reservationService.release(reservationId);
                    return true;
                } catch (InvalidReservationStateException exception) {
                    return false;
                }
            });

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();

            boolean firstSucceeded = first.get(20, TimeUnit.SECONDS);
            boolean secondSucceeded = second.get(20, TimeUnit.SECONDS);

            assertNotEquals(
                    firstSucceeded,
                    secondSucceeded,
                    "Exactly one concurrent release should succeed"
            );

            Reservation savedReservation = reservationRepository
                    .findById(reservationId)
                    .orElseThrow();

            assertEquals(
                    Reservation.Status.RELEASED,
                    savedReservation.getStatus()
            );

            Inventory savedInventory = inventoryRepository
                    .findByProductId(product.getId())
                    .orElseThrow();

            assertEquals(5, savedInventory.getAvailableQuantity());
            assertEquals(0, savedInventory.getReservedQuantity());

            assertReservedInventoryMatchesReservations(
                    savedInventory.getId()
            );

        } finally {
            start.countDown();
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(10, TimeUnit.SECONDS),
                    "Executor should terminate"
            );
        }
    }

    @Test
    void concurrentFulfillmentOfSameReservation_shouldFulfillExactlyOnce()
            throws Exception {

        String sku = "FULFILL-" + UUID.randomUUID();

        Product product = productRepository.saveAndFlush(
                new Product(
                        "Fulfillment Test Product",
                        "Product for concurrent fulfillment testing",
                        sku,
                        new BigDecimal("100.00")
                )
        );

        inventoryRepository.saveAndFlush(new Inventory(product, 5));

        ReservationResponse createdReservation =
                reservationService.reserve(product.getId(), 2);

        Long reservationId = createdReservation.id();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<Boolean> first = executor.submit(() -> {
                ready.countDown();
                start.await();

                try {
                    reservationService.fulfill(reservationId);
                    return true;
                } catch (InvalidReservationStateException exception) {
                    return false;
                }
            });

            Future<Boolean> second = executor.submit(() -> {
                ready.countDown();
                start.await();

                try {
                    reservationService.fulfill(reservationId);
                    return true;
                } catch (InvalidReservationStateException exception) {
                    return false;
                }
            });

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();

            boolean firstSucceeded = first.get(20, TimeUnit.SECONDS);
            boolean secondSucceeded = second.get(20, TimeUnit.SECONDS);

            assertNotEquals(
                    firstSucceeded,
                    secondSucceeded,
                    "Exactly one concurrent fulfillment should succeed"
            );

            Reservation savedReservation = reservationRepository
                    .findById(reservationId)
                    .orElseThrow();

            assertEquals(
                    Reservation.Status.FULFILLED,
                    savedReservation.getStatus()
            );

            Inventory savedInventory = inventoryRepository
                    .findByProductId(product.getId())
                    .orElseThrow();

            // Fulfillment consumes reserved stock.
            assertEquals(3, savedInventory.getAvailableQuantity());
            assertEquals(0, savedInventory.getReservedQuantity());

            assertReservedInventoryMatchesReservations(
                    savedInventory.getId()
            );

        } finally {
            start.countDown();
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(10, TimeUnit.SECONDS),
                    "Executor should terminate"
            );
        }
    }

    @Test
    void concurrentReservationAttempts_shouldNeverOversellInventory()
            throws Exception {

        String sku = "STOCK-" + UUID.randomUUID();

        Product product = productRepository.saveAndFlush(
                new Product(
                        "High Demand Product",
                        "Product for overselling concurrency testing",
                        sku,
                        new BigDecimal("100.00")
                )
        );

        inventoryRepository.saveAndFlush(new Inventory(product, 100));

        int totalAttempts = 1000;
        int workerCount = 50;

        AtomicInteger successfulReservations = new AtomicInteger();
        AtomicInteger rejectedReservations = new AtomicInteger();

        CountDownLatch ready = new CountDownLatch(workerCount);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor =
                Executors.newFixedThreadPool(workerCount);

        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < totalAttempts; i++) {

                Future<?> future = executor.submit(() -> {
                    ready.countDown();
                    start.await();

                    try {
                        reservationService.reserve(product.getId(), 1);
                        successfulReservations.incrementAndGet();

                    } catch (IllegalArgumentException exception) {
                        rejectedReservations.incrementAndGet();
                    }

                    return null;
                });

                futures.add(future);
            }

            assertTrue(
                    ready.await(20, TimeUnit.SECONDS),
                    "All worker threads should be ready"
            );

            start.countDown();

            for (Future<?> future : futures) {
                future.get(120, TimeUnit.SECONDS);
            }

            assertEquals(
                    100,
                    successfulReservations.get(),
                    "Exactly 100 reservations should succeed"
            );

            assertEquals(
                    900,
                    rejectedReservations.get(),
                    "The remaining 900 reservations should be rejected"
            );

            Inventory savedInventory = inventoryRepository
                    .findByProductId(product.getId())
                    .orElseThrow();

            assertEquals(0, savedInventory.getAvailableQuantity());
            assertEquals(100, savedInventory.getReservedQuantity());

            assertTrue(
                    savedInventory.getAvailableQuantity() >= 0,
                    "Inventory must never become negative"
            );

            assertEquals(
                    100,
                    reservationRepository
                            .findAllByInventoryId(savedInventory.getId())
                            .size(),
                    "Exactly 100 reservation records should exist"
            );

            assertReservedInventoryMatchesReservations(
                    savedInventory.getId()
            );

        } finally {
            start.countDown();
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(30, TimeUnit.SECONDS),
                    "Executor should terminate"
            );
        }
    }

    @Test
    void expiredReservation_shouldRestoreInventoryExactlyOnce() {

        String sku = "EXPIRE-" + UUID.randomUUID();

        Product product = productRepository.saveAndFlush(
                new Product(
                        "Expiration Test Product",
                        "Product for reservation expiration testing",
                        sku,
                        new BigDecimal("100.00")
                )
        );

        inventoryRepository.saveAndFlush(new Inventory(product, 5));

        ReservationResponse createdReservation =
                reservationService.reserve(product.getId(), 2);

        Long reservationId = createdReservation.id();

        Inventory inventoryAfterReservation = inventoryRepository
                .findByProductId(product.getId())
                .orElseThrow();

        assertEquals(3, inventoryAfterReservation.getAvailableQuantity());
        assertEquals(2, inventoryAfterReservation.getReservedQuantity());

        assertReservedInventoryMatchesReservations(
                inventoryAfterReservation.getId()
        );

        Instant expiredTime = Instant.now().minusSeconds(60);

        jdbcTemplate.update(
                "UPDATE reservations SET expires_at = ? WHERE id = ?",
                Timestamp.from(expiredTime),
                reservationId
        );

        int firstExpirationCount =
                reservationExpirationService.expireOverdueReservations();

        assertEquals(1, firstExpirationCount);

        Reservation expiredReservation = reservationRepository
                .findById(reservationId)
                .orElseThrow();

        assertEquals(
                Reservation.Status.EXPIRED,
                expiredReservation.getStatus()
        );

        Inventory inventoryAfterExpiration = inventoryRepository
                .findByProductId(product.getId())
                .orElseThrow();

        assertEquals(5, inventoryAfterExpiration.getAvailableQuantity());
        assertEquals(0, inventoryAfterExpiration.getReservedQuantity());

        assertReservedInventoryMatchesReservations(
                inventoryAfterExpiration.getId()
        );

        int secondExpirationCount =
                reservationExpirationService.expireOverdueReservations();

        assertEquals(0, secondExpirationCount);

        Inventory finalInventory = inventoryRepository
                .findByProductId(product.getId())
                .orElseThrow();

        assertEquals(5, finalInventory.getAvailableQuantity());
        assertEquals(0, finalInventory.getReservedQuantity());

        assertReservedInventoryMatchesReservations(finalInventory.getId());
    }

    @Test
    void paymentPendingReservation_shouldNotBeExpiredOrReleaseInventory() {

        String sku = "PAYMENT-PENDING-EXPIRY-" + UUID.randomUUID();

        Product product = productRepository.saveAndFlush(
                new Product(
                        "Payment Pending Product",
                        "Product for payment pending expiry testing",
                        sku,
                        new BigDecimal("100.00")
                )
        );

        Inventory inventory = inventoryRepository.saveAndFlush(
                new Inventory(product, 5)
        );

        ReservationResponse createdReservation =
                reservationService.reserve(product.getId(), 2);

        Long reservationId = createdReservation.id();

        assertTrue(
                reservationService.protectAllForPayment(
                        List.of(reservationId)
                )
        );

        jdbcTemplate.update(
                "UPDATE reservations SET expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(60)),
                reservationId
        );

        int expirationCount =
                reservationExpirationService.expireOverdueReservations();

        assertEquals(0, expirationCount);

        Reservation savedReservation = reservationRepository
                .findById(reservationId)
                .orElseThrow();

        assertEquals(
                Reservation.Status.PAYMENT_PENDING,
                savedReservation.getStatus()
        );

        Inventory savedInventory = inventoryRepository
                .findByProductId(product.getId())
                .orElseThrow();

        assertEquals(3, savedInventory.getAvailableQuantity());
        assertEquals(2, savedInventory.getReservedQuantity());

        assertReservedInventoryMatchesReservations(inventory.getId());
    }

    @Test
    void expirationWorkerShouldSkipReservationProtectedWhileWaitingForInventoryLock()
            throws Exception {

        String sku = "EXPIRY-PAYMENT-RACE-" + UUID.randomUUID();

        Product product = productRepository.saveAndFlush(
                new Product(
                        "Expiry Payment Race Product",
                        "Product for expiry and payment concurrency testing",
                        sku,
                        new BigDecimal("100.00")
                )
        );

        Inventory inventory = inventoryRepository.saveAndFlush(
                new Inventory(product, 5)
        );

        ReservationResponse createdReservation =
                reservationService.reserve(product.getId(), 2);

        Long reservationId = createdReservation.id();

        jdbcTemplate.update(
                "UPDATE reservations SET expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(60)),
                reservationId
        );

        ExecutorService executor = Executors.newSingleThreadExecutor();

        try (Connection blocker = dataSource.getConnection()) {

            blocker.setAutoCommit(false);

            int blockerPid;

            try (var statement = blocker.createStatement();
                 var result = statement.executeQuery(
                         "SELECT pg_backend_pid()"
                 )) {
                assertTrue(result.next());
                blockerPid = result.getInt(1);
            }

            // Hold the inventory lock so the expiry worker must wait.
            try (var statement = blocker.prepareStatement(
                    "SELECT id FROM inventory WHERE id = ? FOR UPDATE"
            )) {
                statement.setLong(1, inventory.getId());

                try (var result = statement.executeQuery()) {
                    assertTrue(result.next());
                }
            }

            Future<Integer> expiration = executor.submit(
                    reservationExpirationService::expireOverdueReservations
            );

            // Confirm PostgreSQL reports the expiry worker waiting
            // on the inventory lock held by this transaction.
            long deadline = System.nanoTime()
                    + TimeUnit.SECONDS.toNanos(10);

            boolean workerBlocked = false;

            while (System.nanoTime() < deadline) {

                Integer waitingSessions = jdbcTemplate.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM pg_stat_activity
                        WHERE datname = current_database()
                          AND wait_event_type = 'Lock'
                          AND ? = ANY(pg_blocking_pids(pid))
                        """,
                        Integer.class,
                        blockerPid
                );

                if (waitingSessions != null && waitingSessions > 0) {
                    workerBlocked = true;
                    break;
                }

                Thread.sleep(25);
            }

            assertTrue(
                    workerBlocked,
                    "Expiry worker should be blocked by the inventory lock"
            );

            // Simulate payment protection winning while expiry waits.
            try (var statement = blocker.prepareStatement(
                    """
                    UPDATE reservations
                    SET status = 'PAYMENT_PENDING'
                    WHERE id = ?
                    """
            )) {
                statement.setLong(1, reservationId);
                assertEquals(1, statement.executeUpdate());
            }

            blocker.commit();

            // The expiry worker must recheck the status after acquiring
            // the inventory lock and skip this reservation.
            assertEquals(0, expiration.get(20, TimeUnit.SECONDS));

            Reservation savedReservation = reservationRepository
                    .findById(reservationId)
                    .orElseThrow();

            assertEquals(
                    Reservation.Status.PAYMENT_PENDING,
                    savedReservation.getStatus()
            );

            Inventory savedInventory = inventoryRepository
                    .findByProductId(product.getId())
                    .orElseThrow();

            assertEquals(3, savedInventory.getAvailableQuantity());
            assertEquals(2, savedInventory.getReservedQuantity());

            assertReservedInventoryMatchesReservations(
                    savedInventory.getId()
            );

        } finally {
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(10, TimeUnit.SECONDS),
                    "Executor should terminate"
            );
        }
    }

    @Test
    void fulfillingExpiredReservation_shouldExpireAndRestoreInventory() {

        String sku = "EXPIRE-FULFILL-" + UUID.randomUUID();

        Product product = productRepository.saveAndFlush(
                new Product(
                        "Expired Fulfillment Product",
                        "Product for expired fulfillment testing",
                        sku,
                        new BigDecimal("100.00")
                )
        );

        inventoryRepository.saveAndFlush(new Inventory(product, 5));

        ReservationResponse createdReservation =
                reservationService.reserve(product.getId(), 2);

        Long reservationId = createdReservation.id();

        jdbcTemplate.update(
                "UPDATE reservations SET expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(60)),
                reservationId
        );

        ReservationResponse response =
                reservationService.fulfill(reservationId);

        assertEquals(Reservation.Status.EXPIRED, response.status());

        Reservation savedReservation = reservationRepository
                .findById(reservationId)
                .orElseThrow();

        assertEquals(
                Reservation.Status.EXPIRED,
                savedReservation.getStatus()
        );

        Inventory savedInventory = inventoryRepository
                .findByProductId(product.getId())
                .orElseThrow();

        assertEquals(5, savedInventory.getAvailableQuantity());
        assertEquals(0, savedInventory.getReservedQuantity());

        assertReservedInventoryMatchesReservations(
                savedInventory.getId()
        );

        assertEquals(
                0,
                reservationExpirationService.expireOverdueReservations(),
                "The scheduler must not expire or restore this reservation again"
        );

        Inventory finalInventory = inventoryRepository
                .findByProductId(product.getId())
                .orElseThrow();

        assertEquals(5, finalInventory.getAvailableQuantity());
        assertEquals(0, finalInventory.getReservedQuantity());

        assertReservedInventoryMatchesReservations(finalInventory.getId());
    }

    @Test
    void releasingExpiredReservation_shouldExpireAndRestoreInventory() {

        String sku = "EXPIRE-RELEASE-" + UUID.randomUUID();

        Product product = productRepository.saveAndFlush(
                new Product(
                        "Expired Release Product",
                        "Product for expired release testing",
                        sku,
                        new BigDecimal("100.00")
                )
        );

        inventoryRepository.saveAndFlush(new Inventory(product, 5));

        ReservationResponse createdReservation =
                reservationService.reserve(product.getId(), 2);

        Long reservationId = createdReservation.id();

        jdbcTemplate.update(
                "UPDATE reservations SET expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(60)),
                reservationId
        );

        ReservationResponse response =
                reservationService.release(reservationId);

        assertEquals(Reservation.Status.EXPIRED, response.status());

        Reservation savedReservation = reservationRepository
                .findById(reservationId)
                .orElseThrow();

        assertEquals(
                Reservation.Status.EXPIRED,
                savedReservation.getStatus()
        );

        Inventory savedInventory = inventoryRepository
                .findByProductId(product.getId())
                .orElseThrow();

        assertEquals(5, savedInventory.getAvailableQuantity());
        assertEquals(0, savedInventory.getReservedQuantity());

        assertReservedInventoryMatchesReservations(
                savedInventory.getId()
        );

        assertEquals(
                0,
                reservationExpirationService.expireOverdueReservations(),
                "The scheduler must not restore inventory a second time"
        );

        Inventory finalInventory = inventoryRepository
                .findByProductId(product.getId())
                .orElseThrow();

        assertEquals(5, finalInventory.getAvailableQuantity());
        assertEquals(0, finalInventory.getReservedQuantity());

        assertReservedInventoryMatchesReservations(finalInventory.getId());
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
}
