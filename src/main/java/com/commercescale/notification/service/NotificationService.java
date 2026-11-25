
package com.commercescale.notification.service;

import com.commercescale.notification.dto.CommerceEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class NotificationService {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public NotificationService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public boolean registerEvent(CommerceEvent event) {
        validateEvent(event);

        String payload = objectMapper.writeValueAsString(event.payload());

        int inserted = jdbcTemplate.update("""
                INSERT INTO notification_inbox (
                    event_id,
                    event_type,
                    aggregate_type,
                    aggregate_id,
                    payload
                )
                VALUES (?, ?, ?, ?, CAST(? AS jsonb))
                ON CONFLICT (event_id) DO NOTHING
                """,
                event.eventId(),
                event.eventType(),
                event.aggregateType(),
                event.aggregateId(),
                payload
        );

        return inserted == 1;
    }

    private void validateEvent(CommerceEvent event) {
        if (event == null
                || event.eventId() == null
                || event.eventType() == null
                || event.eventType().isBlank()
                || event.aggregateType() == null
                || event.aggregateType().isBlank()
                || event.aggregateId() == null
                || event.aggregateId() <= 0
                || event.payload() == null
                || event.payload().isNull()) {
            throw new IllegalArgumentException("Invalid commerce event");
        }
    }
}
