
package com.commercescale.notification.service;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class EmailProvider implements EmailSender {

    private static final Logger log =
            LoggerFactory.getLogger(EmailProvider.class);

    private final JdbcTemplate jdbcTemplate;

    public EmailProvider(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public boolean send(
            UUID eventId,
            String recipient,
            String subject,
            String message
    ) {
        if (eventId == null) {
            throw new IllegalArgumentException("Event ID is required");
        }

        if (recipient == null || recipient.isBlank()) {
            throw new IllegalArgumentException("Email recipient is required");
        }

        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("Email subject is required");
        }

        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("Email message is required");
        }

        int inserted = jdbcTemplate.update(
                """
                INSERT INTO notification_deliveries (
                    event_id,
                    recipient,
                    subject,
                    message
                )
                VALUES (?, ?, ?, ?)
                ON CONFLICT (event_id) DO NOTHING
                """,
                eventId,
                recipient,
                subject,
                message
        );

        if (inserted == 0) {
            log.info(
                    "Skipping duplicate simulated email for event {}",
                    eventId
            );
            return false;
        }

        log.info(
                """
                ===== SIMULATED EMAIL =====
                To: {}
                Subject: {}
                Message: {}
                ===========================
                """,
                recipient,
                subject,
                message
        );

        return true;
    }
}
