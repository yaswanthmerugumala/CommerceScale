
package com.commercescale.notification.service;

import com.commercescale.notification.dto.NotificationClaim;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "app.outbox.publisher.enabled=false",
        "app.notification.processor.enabled=false"
})
@Testcontainers
class NotificationClaimServiceIntegrationTest {

    private static final AtomicInteger COUNTER = new AtomicInteger();

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17")
                    .withDatabaseName("commercescale_notification_test")
                    .withUsername("test_user")
                    .withPassword("test_password");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);

        registry.add(
                "app.jwt.secret",
                () -> java.util.Base64.getEncoder().encodeToString(
                        "01234567890123456789012345678901"
                                .getBytes(StandardCharsets.UTF_8)
                )
        );
    }

    @Autowired
    private NotificationClaimService claimService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanNotificationInbox() {
        jdbcTemplate.update("DELETE FROM notification_inbox");
    }

    @Test
    void workerShouldClaimPendingNotifications() {

        UUID firstEvent = createEvent();
        UUID secondEvent = createEvent();

        List<NotificationClaim> claims = claimService.claimBatch(
                "worker-1",
                10,
                Duration.ofMinutes(3)
        );

        assertEquals(2, claims.size());

        Set<UUID> claimedEvents = new HashSet<>();
        claims.forEach(claim -> claimedEvents.add(claim.eventId()));

        assertTrue(claimedEvents.contains(firstEvent));
        assertTrue(claimedEvents.contains(secondEvent));

        for (NotificationClaim claim : claims) {
            assertNotNull(claim.claimToken());

            String status = jdbcTemplate.queryForObject(
                    "SELECT status FROM notification_inbox WHERE event_id = ?",
                    String.class,
                    claim.eventId()
            );

            assertEquals("PROCESSING", status);
        }
    }

    @Test
    void concurrentWorkersShouldNotClaimSameNotification()
            throws Exception {

        UUID eventId = createEvent();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch startSignal = new CountDownLatch(1);

        try {
            Future<List<NotificationClaim>> firstWorker =
                    executor.submit(() -> {
                        startSignal.await();
                        return claimService.claimBatch(
                                "worker-1",
                                1,
                                Duration.ofMinutes(3)
                        );
                    });

            Future<List<NotificationClaim>> secondWorker =
                    executor.submit(() -> {
                        startSignal.await();
                        return claimService.claimBatch(
                                "worker-2",
                                1,
                                Duration.ofMinutes(3)
                        );
                    });

            startSignal.countDown();

            List<NotificationClaim> firstClaims =
                    firstWorker.get(10, TimeUnit.SECONDS);

            List<NotificationClaim> secondClaims =
                    secondWorker.get(10, TimeUnit.SECONDS);

            int totalClaims = firstClaims.size() + secondClaims.size();

            assertEquals(1, totalClaims);

            NotificationClaim claimed =
                    firstClaims.isEmpty()
                            ? secondClaims.get(0)
                            : firstClaims.get(0);

            assertEquals(eventId, claimed.eventId());

        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void expiredLeaseShouldBeReclaimedAndOldTokenRejected()
            throws InterruptedException {

        UUID eventId = createEvent();

        List<NotificationClaim> firstClaims =
                claimService.claimBatch(
                        "worker-1",
                        1,
                        Duration.ofMillis(100)
                );

        assertEquals(1, firstClaims.size());

        NotificationClaim firstClaim = firstClaims.get(0);

        Thread.sleep(300);

        List<NotificationClaim> secondClaims =
                claimService.claimBatch(
                        "worker-2",
                        1,
                        Duration.ofMinutes(3)
                );

        assertEquals(1, secondClaims.size());

        NotificationClaim secondClaim = secondClaims.get(0);

        assertEquals(eventId, secondClaim.eventId());
        assertNotEquals(firstClaim.claimToken(), secondClaim.claimToken());

        assertFalse(
                claimService.acknowledge(
                        eventId,
                        firstClaim.claimToken()
                )
        );

        assertTrue(
                claimService.acknowledge(
                        eventId,
                        secondClaim.claimToken()
                )
        );

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM notification_inbox WHERE event_id = ?",
                String.class,
                eventId
        );

        assertEquals("PROCESSED", status);
    }

    @Test
    void failedNotificationShouldRetryAndEventuallyBecomeFailed() {

        UUID eventId = createEvent();

        List<NotificationClaim> firstClaims =
                claimService.claimBatch(
                        "worker-1",
                        1,
                        Duration.ofMinutes(3)
                );

        NotificationClaim firstClaim = firstClaims.get(0);

        assertTrue(
                claimService.recordFailure(
                        eventId,
                        firstClaim.claimToken(),
                        "Simulated email provider failure",
                        Duration.ofSeconds(5),
                        2
                )
        );

        String firstStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM notification_inbox WHERE event_id = ?",
                String.class,
                eventId
        );

        assertEquals("RECEIVED", firstStatus);

        Integer firstAttempts = jdbcTemplate.queryForObject(
                "SELECT attempts FROM notification_inbox WHERE event_id = ?",
                Integer.class,
                eventId
        );

        assertEquals(1, firstAttempts);

        // Make the retry eligible immediately for this test.
        jdbcTemplate.update("""
                UPDATE notification_inbox
                SET next_attempt_at = statement_timestamp()
                WHERE event_id = ?
                """, eventId);

        List<NotificationClaim> secondClaims =
                claimService.claimBatch(
                        "worker-2",
                        1,
                        Duration.ofMinutes(3)
                );

        assertEquals(1, secondClaims.size());

        assertTrue(
                claimService.recordFailure(
                        eventId,
                        secondClaims.get(0).claimToken(),
                        "Simulated email provider failure",
                        Duration.ofSeconds(5),
                        2
                )
        );

        String finalStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM notification_inbox WHERE event_id = ?",
                String.class,
                eventId
        );

        assertEquals("FAILED", finalStatus);

        Integer finalAttempts = jdbcTemplate.queryForObject(
                "SELECT attempts FROM notification_inbox WHERE event_id = ?",
                Integer.class,
                eventId
        );

        assertEquals(2, finalAttempts);
    }

    @Test
    void adminRetryShouldRequeueFailedNotificationAndPreserveAttempts() {

        UUID eventId = createEvent();

        jdbcTemplate.update("""
                UPDATE notification_inbox
                SET status = 'FAILED',
                    attempts = 5,
                    last_error = 'Previous processing failure',
                    claimed_by = 'old-worker',
                    claim_token = gen_random_uuid(),
                    locked_until = statement_timestamp() + INTERVAL '5 minutes'
                WHERE event_id = ?
                """,
                eventId
        );

        assertTrue(claimService.retryFailedNotification(eventId));

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM notification_inbox WHERE event_id = ?",
                String.class,
                eventId
        );

        assertEquals("RECEIVED", status);

        Integer attempts = jdbcTemplate.queryForObject(
                "SELECT attempts FROM notification_inbox WHERE event_id = ?",
                Integer.class,
                eventId
        );

        assertEquals(5, attempts);

        String lastError = jdbcTemplate.queryForObject(
                "SELECT last_error FROM notification_inbox WHERE event_id = ?",
                String.class,
                eventId
        );

        assertEquals("Previous processing failure", lastError);

        Integer clearedLeaseFields = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM notification_inbox
                WHERE event_id = ?
                  AND claimed_by IS NULL
                  AND claim_token IS NULL
                  AND locked_until IS NULL
                """,
                Integer.class,
                eventId
        );

        assertEquals(1, clearedLeaseFields);
    }

    @Test
    void adminRetryShouldRejectNotificationThatIsNotFailed() {

        UUID eventId = createEvent();

        assertFalse(claimService.retryFailedNotification(eventId));

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM notification_inbox WHERE event_id = ?",
                String.class,
                eventId
        );

        assertEquals("RECEIVED", status);
    }

    @Test
    void repeatedWorkerCrashesShouldEventuallyFailNotification()
            throws InterruptedException {

        UUID eventId = createEvent();

        int maxAttempts = 5;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {

            List<NotificationClaim> claims = claimService.claimBatch(
                    "crashing-worker-" + attempt,
                    1,
                    Duration.ofMillis(100)
            );

            assertEquals(1, claims.size());
            assertEquals(eventId, claims.get(0).eventId());

            Thread.sleep(200);
        }

        // The fifth expired lease exhausts the retry budget.
        List<NotificationClaim> finalClaims = claimService.claimBatch(
                "final-worker",
                1,
                Duration.ofSeconds(30)
        );

        assertTrue(finalClaims.isEmpty());

        Integer attempts = jdbcTemplate.queryForObject(
                """
                SELECT attempts
                FROM notification_inbox
                WHERE event_id = ?
                """,
                Integer.class,
                eventId
        );

        String status = jdbcTemplate.queryForObject(
                """
                SELECT status
                FROM notification_inbox
                WHERE event_id = ?
                """,
                String.class,
                eventId
        );

        assertEquals(maxAttempts, attempts);
        assertEquals("FAILED", status);
    }

    private UUID createEvent() {

        UUID eventId = UUID.randomUUID();

        jdbcTemplate.update("""
                INSERT INTO notification_inbox (
                    event_id,
                    event_type,
                    aggregate_type,
                    aggregate_id,
                    payload,
                    next_attempt_at
                )
                VALUES (
                    ?, 'TEST_EVENT', 'TEST', ?,
                    '{"message":"test"}'::jsonb,
                    statement_timestamp() - INTERVAL '1 second'
                )
                """,
                eventId,
                COUNTER.incrementAndGet()
        );

        return eventId;
    }
}
