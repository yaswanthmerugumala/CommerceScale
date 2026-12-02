
package com.commercescale.notification.service;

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
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "app.outbox.publisher.enabled=false",
        "app.notification.processor.enabled=false"
})
@Testcontainers
class EmailProviderIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17")
                    .withDatabaseName("commercescale_email_test")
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
    private EmailProvider emailProvider;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void duplicateEventShouldCreateOnlyOneDelivery() {
        UUID eventId = UUID.randomUUID();

        boolean firstDelivery = emailProvider.send(
                eventId,
                "customer@example.com",
                "Order received",
                "Your order 12345 has been received."
        );

        boolean secondDelivery = emailProvider.send(
                eventId,
                "customer@example.com",
                "Order received",
                "Your order 12345 has been received."
        );

        assertTrue(firstDelivery);
        assertFalse(secondDelivery);

        Integer deliveryCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM notification_deliveries
                WHERE event_id = ?
                """,
                Integer.class,
                eventId
        );

        assertEquals(1, deliveryCount);
    }

    @Test
    void differentEventsShouldCreateSeparateDeliveries() {
        UUID firstEventId = UUID.randomUUID();
        UUID secondEventId = UUID.randomUUID();

        assertTrue(emailProvider.send(
                firstEventId,
                "customer@example.com",
                "Order received",
                "Your order 12345 has been received."
        ));

        assertTrue(emailProvider.send(
                secondEventId,
                "customer@example.com",
                "Payment successful",
                "Payment for order 12345 was successful."
        ));

        Integer deliveryCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM notification_deliveries
                WHERE event_id IN (?, ?)
                """,
                Integer.class,
                firstEventId,
                secondEventId
        );

        assertEquals(2, deliveryCount);
    }

    @Test
    void missingEventIdShouldBeRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> emailProvider.send(
                        null,
                        "customer@example.com",
                        "Order received",
                        "Your order 12345 has been received."
                )
        );
    }
}
