
package com.commercescale.outbox.service;

import com.commercescale.outbox.entity.OutboxEvent;
import com.commercescale.outbox.repository.OutboxEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Testcontainers
class OutboxEventServiceIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17")
                    .withDatabaseName("commercescale_outbox_test")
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
                () -> Base64.getEncoder().encodeToString(
                        "01234567890123456789012345678901"
                                .getBytes(StandardCharsets.UTF_8)
                )
        );
    }

    @Autowired
    private OutboxEventService outboxEventService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void shouldPersistEventAndJsonPayload() throws Exception {
        JsonNode payload = objectMapper.readTree("""
                {
                    "orderId": 1001,
                    "userId": 501,
                    "status": "PENDING_PAYMENT"
                }
                """);

        OutboxEvent savedEvent = outboxEventService.recordEvent(
                "ORDER",
                1001L,
                "ORDER_CREATED",
                payload
        );

        assertNotNull(savedEvent.getId());

        OutboxEvent persistedEvent = outboxEventRepository
                .findById(savedEvent.getId())
                .orElseThrow();

        assertEquals("ORDER", persistedEvent.getAggregateType());
        assertEquals(1001L, persistedEvent.getAggregateId());
        assertEquals("ORDER_CREATED", persistedEvent.getEventType());

        assertEquals(
                1001,
                persistedEvent.getPayload().get("orderId").intValue()
        );

        assertEquals(
                501,
                persistedEvent.getPayload().get("userId").intValue()
        );

        assertEquals(
                "PENDING_PAYMENT",
                persistedEvent.getPayload().get("status").stringValue()
        );

        assertNotNull(persistedEvent.getCreatedAt());
        assertNull(persistedEvent.getPublishedAt());
        assertEquals(0, persistedEvent.getAttempts());
        assertNotNull(persistedEvent.getNextAttemptAt());
    }

    @Test
    void shouldRollbackEventWhenSurroundingTransactionRollsBack()
            throws Exception {

        JsonNode payload = objectMapper.readTree("""
                {
                    "orderId": 2001,
                    "status": "PENDING_PAYMENT"
                }
                """);

        long eventsBefore = outboxEventRepository.count();

        TransactionTemplate transactionTemplate =
                new TransactionTemplate(transactionManager);

        transactionTemplate.executeWithoutResult(status -> {
            outboxEventService.recordEvent(
                    "ORDER",
                    2001L,
                    "ORDER_CREATED",
                    payload
            );

            status.setRollbackOnly();
        });

        assertEquals(
                eventsBefore,
                outboxEventRepository.count()
        );
    }
}
