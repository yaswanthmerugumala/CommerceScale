
package com.commercescale.notification.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "app.outbox.publisher.enabled=false",
        "app.notification.processor.enabled=false"
})
@AutoConfigureMockMvc
@Testcontainers
class NotificationAdminControllerIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17")
                    .withDatabaseName("commercescale_admin_test")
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
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void adminShouldBeAbleToListFailedNotifications() throws Exception {

        UUID eventId = createFailedNotification();

        Long adminId = createUser("ADMIN");

        mockMvc.perform(get("/api/v1/admin/notifications/failed")
                        .with(adminJwt(adminId, "admin-list@example.com"))
                        .param("page", "0")
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.content[0].eventId")
                        .value(eventId.toString()))
                .andExpect(jsonPath("$.content[0].attempts").value(5));
    }

    @Test
    void customerShouldNotBeAbleToListFailedNotifications()
            throws Exception {

        Long customerId = createUser("CUSTOMER");

        mockMvc.perform(get("/api/v1/admin/notifications/failed")
                        .with(customerJwt(
                                customerId,
                                "customer-list@example.com"
                        )))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminShouldRetryFailedNotificationAndCreateAuditRecord()
            throws Exception {

        UUID eventId = createFailedNotification();

        Long adminId = createUser("ADMIN");
        String adminEmail = "admin-retry@example.com";

        mockMvc.perform(post(
                        "/api/v1/admin/notifications/{eventId}/retry",
                        eventId
                )
                        .with(adminJwt(adminId, adminEmail))
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message")
                        .value("Notification queued for retry"));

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

        Integer auditCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM notification_retry_audit
                WHERE event_id = ?
                  AND retried_by_user_id = ?
                  AND retried_by_email = ?
                """,
                Integer.class,
                eventId,
                adminId,
                adminEmail
        );

        assertEquals(1, auditCount);
    }

    @Test
    void customerShouldNotBeAbleToRetryFailedNotification()
            throws Exception {

        UUID eventId = createFailedNotification();

        Long customerId = createUser("CUSTOMER");

        mockMvc.perform(post(
                        "/api/v1/admin/notifications/{eventId}/retry",
                        eventId
                )
                        .with(customerJwt(
                                customerId,
                                "customer-retry@example.com"
                        )))
                .andExpect(status().isForbidden());

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM notification_inbox WHERE event_id = ?",
                String.class,
                eventId
        );

        assertEquals("FAILED", status);
    }

    @Test
    void retryingNotificationThatIsNotFailedShouldReturnConflict()
            throws Exception {

        UUID eventId = createReceivedNotification();

        Long adminId = createUser("ADMIN");

        mockMvc.perform(post(
                        "/api/v1/admin/notifications/{eventId}/retry",
                        eventId
                )
                        .with(adminJwt(
                                adminId,
                                "admin-conflict@example.com"
                        )))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("Notification does not exist or is not in FAILED status"));

        Integer auditCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notification_retry_audit WHERE event_id = ?",
                Integer.class,
                eventId
        );

        assertEquals(0, auditCount);
    }

    @Test
    void auditFailureShouldRollbackNotificationRetry() {

        UUID eventId = createFailedNotification();

        // This user ID intentionally does not exist in app_users.
        Long nonexistentUserId = 999999999L;

        assertThrows(Exception.class, () ->
                mockMvc.perform(post(
                                "/api/v1/admin/notifications/{eventId}/retry",
                                eventId
                        )
                                .with(adminJwt(
                                        nonexistentUserId,
                                        "missing-user@example.com"
                                ))
                                .contentType(MediaType.APPLICATION_JSON))
                        .andReturn()
        );

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM notification_inbox WHERE event_id = ?",
                String.class,
                eventId
        );

        assertEquals(
                "FAILED",
                status,
                "Notification retry must roll back when audit insertion fails"
        );
    }

    private UUID createFailedNotification() {

        UUID eventId = createReceivedNotification();

        jdbcTemplate.update("""
                UPDATE notification_inbox
                SET status = 'FAILED',
                    attempts = 5,
                    last_error = 'Simulated processing failure'
                WHERE event_id = ?
                """,
                eventId
        );

        return eventId;
    }

    private UUID createReceivedNotification() {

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
                    '{"message":"integration test"}'::jsonb,
                    CURRENT_TIMESTAMP - INTERVAL '1 second'
                )
                """,
                eventId,
                Math.abs(eventId.getMostSignificantBits())
        );

        return eventId;
    }

    private Long createUser(String role) {

        String email = "test-" + UUID.randomUUID() + "@example.com";

        return jdbcTemplate.queryForObject("""
                INSERT INTO app_users (
                    email,
                    password_hash,
                    created_at,
                    role
                )
                VALUES (?, ?, CURRENT_TIMESTAMP, ?)
                RETURNING id
                """,
                Long.class,
                email,
                "integration-test-password-hash",
                role
        );
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor
    adminJwt(Long userId, String email) {

        return jwt()
                .jwt(token -> token
                        .subject(userId.toString())
                        .claim("email", email))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor
    customerJwt(Long userId, String email) {

        return jwt()
                .jwt(token -> token
                        .subject(userId.toString())
                        .claim("email", email))
                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }
}
