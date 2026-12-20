
package com.commercescale.outbox.service;

import com.commercescale.outbox.dto.OutboxEventClaim;
import com.commercescale.outbox.entity.OutboxEvent;
import com.commercescale.outbox.repository.OutboxEventRepository;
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
import tools.jackson.databind.ObjectMapper;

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
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Testcontainers
class OutboxEventClaimServiceIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17")
                    .withDatabaseName("commercescale_claim_test")
                    .withUsername("test_user")
                    .withPassword("test_password");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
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
                () -> java.util.Base64.getEncoder().encodeToString(
                        "01234567890123456789012345678901"
                                .getBytes(StandardCharsets.UTF_8)
                )
        );
    }

    @Autowired
    private OutboxEventClaimService claimService;

    @Autowired
    private OutboxEventService outboxEventService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("""
                DELETE FROM outbox_events
                WHERE aggregate_type = 'TEST'
                  AND event_type = 'TEST_EVENT'
                """);
    }

    @Test
    void shouldClaimEventAndAcknowledgeIt() throws Exception {
        OutboxEvent event = createEvent(1001L);

        List<OutboxEventClaim> claims = claimService.claimBatch(
                "publisher-1",
                10,
                Duration.ofMinutes(1)
        );

        assertEquals(1, claims.size());

        OutboxEventClaim claim = claims.getFirst();

        assertEquals(event.getId(), claim.eventId());
        assertEquals("TEST", claim.aggregateType());
        assertEquals(1001L, claim.aggregateId());
        assertEquals("TEST_EVENT", claim.eventType());
        assertNotNull(claim.claimToken());
        assertNotNull(claim.payload());

        assertTrue(
                claimService.acknowledge(
                        claim.eventId(),
                        claim.claimToken()
                )
        );

        OutboxEvent persisted = outboxEventRepository
                .findById(event.getId())
                .orElseThrow();

        assertNotNull(persisted.getPublishedAt());
        assertNull(persisted.getLastError());
    }

    @Test
    void concurrentPublishersShouldClaimDifferentEvents()
            throws Exception {

        for (long id = 1; id <= 10; id++) {
            createEvent(id);
        }

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Future<List<OutboxEventClaim>> firstPublisher =
                    executor.submit(() -> {
                        ready.countDown();

                        if (!start.await(10, TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "Timed out waiting to start"
                            );
                        }

                        return claimService.claimBatch(
                                "publisher-1",
                                5,
                                Duration.ofMinutes(1)
                        );
                    });

            Future<List<OutboxEventClaim>> secondPublisher =
                    executor.submit(() -> {
                        ready.countDown();

                        if (!start.await(10, TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "Timed out waiting to start"
                            );
                        }

                        return claimService.claimBatch(
                                "publisher-2",
                                5,
                                Duration.ofMinutes(1)
                        );
                    });

            assertTrue(
                    ready.await(10, TimeUnit.SECONDS),
                    "Publishers did not become ready"
            );

            start.countDown();

            List<OutboxEventClaim> firstClaims =
                    firstPublisher.get(30, TimeUnit.SECONDS);

            List<OutboxEventClaim> secondClaims =
                    secondPublisher.get(30, TimeUnit.SECONDS);

            assertEquals(5, firstClaims.size());
            assertEquals(5, secondClaims.size());

            Set<UUID> firstIds = new HashSet<>(
                    firstClaims.stream()
                            .map(OutboxEventClaim::eventId)
                            .toList()
            );

            Set<UUID> secondIds = new HashSet<>(
                    secondClaims.stream()
                            .map(OutboxEventClaim::eventId)
                            .toList()
            );

            Set<UUID> intersection = new HashSet<>(firstIds);
            intersection.retainAll(secondIds);

            assertTrue(
                    intersection.isEmpty(),
                    "Publishers must not claim the same event"
            );

            assertEquals(
                    10,
                    Stream.concat(
                            firstIds.stream(),
                            secondIds.stream()
                    ).distinct().count()
            );
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void expiredLeaseShouldBeReclaimedAndOldTokenRejected()
            throws Exception {

        OutboxEvent event = createEvent(2001L);

        OutboxEventClaim originalClaim = claimService.claimBatch(
                "publisher-1",
                1,
                Duration.ofMinutes(1)
        ).getFirst();

        jdbcTemplate.update("""
                UPDATE outbox_events
                SET locked_until = CURRENT_TIMESTAMP
                    - INTERVAL '1 second'
                WHERE id = ?
                """,
                event.getId()
        );

        OutboxEventClaim replacementClaim =
                claimService.claimBatch(
                        "publisher-2",
                        1,
                        Duration.ofMinutes(1)
                ).getFirst();

        assertEquals(event.getId(), replacementClaim.eventId());

        assertNotEquals(
                originalClaim.claimToken(),
                replacementClaim.claimToken()
        );

        assertFalse(
                claimService.acknowledge(
                        originalClaim.eventId(),
                        originalClaim.claimToken()
                ),
                "An expired claim must not acknowledge the event"
        );

        assertTrue(
                claimService.acknowledge(
                        replacementClaim.eventId(),
                        replacementClaim.claimToken()
                )
        );
    }

    @Test
    void failureShouldScheduleRetryAndReleaseLease()
            throws Exception {

        OutboxEvent event = createEvent(3001L);

        OutboxEventClaim claim = claimService.claimBatch(
                "publisher-1",
                1,
                Duration.ofMinutes(1)
        ).getFirst();

        assertTrue(
                claimService.recordFailure(
                        claim.eventId(),
                        claim.claimToken(),
                        "Kafka broker unavailable",
                        Duration.ofMinutes(1)
                )
        );

        OutboxEvent persisted = outboxEventRepository
                .findById(event.getId())
                .orElseThrow();

        assertEquals(1, persisted.getAttempts());
        assertEquals(
                "Kafka broker unavailable",
                persisted.getLastError()
        );

        assertNull(persisted.getPublishedAt());

        List<OutboxEventClaim> immediateRetry =
                claimService.claimBatch(
                        "publisher-2",
                        1,
                        Duration.ofMinutes(1)
                );

        assertTrue(
                immediateRetry.isEmpty(),
                "Event must not be retried before next_attempt_at"
        );

        jdbcTemplate.update("""
                UPDATE outbox_events
                SET next_attempt_at = CURRENT_TIMESTAMP
                    - INTERVAL '1 second'
                WHERE id = ?
                """,
                event.getId()
        );

        List<OutboxEventClaim> retryClaims =
                claimService.claimBatch(
                        "publisher-2",
                        1,
                        Duration.ofMinutes(1)
                );

        assertEquals(1, retryClaims.size());
        assertEquals(event.getId(), retryClaims.getFirst().eventId());

        assertNotEquals(
                claim.claimToken(),
                retryClaims.getFirst().claimToken()
        );
    }

    private OutboxEvent createEvent(long aggregateId)
            throws Exception {

        var payload = objectMapper.readTree("""
                {
                    "aggregateId": %d,
                    "message": "Outbox claim integration test"
                }
                """.formatted(aggregateId));

        return outboxEventService.recordEvent(
                "TEST",
                aggregateId,
                "TEST_EVENT",
                payload
        );
    }


    @Test
    void shouldDeadLetterEventAfterMaximumFailedAttempts() throws Exception {
        OutboxEvent event = createEvent(4001L);

        for (int attempt = 1; attempt <= 10; attempt++) {
            OutboxEventClaim claim = claimService.claimBatch(
                    "publisher-" + attempt,
                    1,
                    Duration.ofMinutes(1)
            ).getFirst();

            assertEquals(event.getId(), claim.eventId());

            assertTrue(claimService.recordFailure(
                    claim.eventId(),
                    claim.claimToken(),
                    "Kafka unavailable",
                    Duration.ofSeconds(5)
            ));

            jdbcTemplate.update("""
                UPDATE outbox_events
                SET next_attempt_at = CURRENT_TIMESTAMP - INTERVAL '1 second'
                WHERE id = ?
                """,
                    event.getId()
            );
        }

        OutboxEvent persisted = outboxEventRepository
                .findById(event.getId())
                .orElseThrow();

        assertEquals(10, persisted.getAttempts());
        assertNotNull(persisted.getDeadLetteredAt());
        assertEquals("Kafka unavailable", persisted.getLastError());

        assertTrue(claimService.claimBatch(
                "publisher-final",
                1,
                Duration.ofMinutes(1)
        ).isEmpty());
    }

    @Test
    void shouldNotDeadLetterEventWhenClaimTokenIsStale() throws Exception {
        OutboxEvent event = createEvent(4002L);

        OutboxEventClaim originalClaim = claimService.claimBatch(
                "publisher-1",
                1,
                Duration.ofMinutes(1)
        ).getFirst();

        jdbcTemplate.update("""
            UPDATE outbox_events
            SET locked_until = CURRENT_TIMESTAMP - INTERVAL '1 second'
            WHERE id = ?
            """,
                event.getId()
        );

        OutboxEventClaim replacementClaim = claimService.claimBatch(
                "publisher-2",
                1,
                Duration.ofMinutes(1)
        ).getFirst();

        assertFalse(claimService.recordFailure(
                originalClaim.eventId(),
                originalClaim.claimToken(),
                "Stale publisher failure",
                Duration.ofSeconds(5)
        ));

        OutboxEvent persisted = outboxEventRepository
                .findById(event.getId())
                .orElseThrow();

        assertEquals(0, persisted.getAttempts());
        assertNull(persisted.getDeadLetteredAt());

        assertTrue(claimService.acknowledge(
                replacementClaim.eventId(),
                replacementClaim.claimToken()
        ));
    }

}
