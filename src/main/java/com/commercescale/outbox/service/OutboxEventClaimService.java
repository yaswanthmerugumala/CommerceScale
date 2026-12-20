
package com.commercescale.outbox.service;

import com.commercescale.outbox.dto.OutboxEventClaim;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Service
public class OutboxEventClaimService {

    private static final int MAX_ATTEMPTS = 10;

    private static final Duration MAX_RETRY_DELAY =
            Duration.ofMinutes(15);

    private static final String CLAIM_SQL = """
            WITH candidates AS (
                SELECT id
                FROM outbox_events
                WHERE published_at IS NULL
                  AND dead_lettered_at IS NULL
                  AND next_attempt_at <= CURRENT_TIMESTAMP
                  AND (
                      locked_until IS NULL
                      OR locked_until <= CURRENT_TIMESTAMP
                  )
                ORDER BY created_at, id
                LIMIT ?
                FOR UPDATE SKIP LOCKED
            )
            UPDATE outbox_events AS event
            SET claimed_by = ?,
                claim_token = gen_random_uuid(),
                locked_until = CURRENT_TIMESTAMP
                    + (? * INTERVAL '1 millisecond')
            FROM candidates
            WHERE event.id = candidates.id
            RETURNING
                event.id,
                event.aggregate_type,
                event.aggregate_id,
                event.event_type,
                event.payload::text AS payload,
                event.claim_token
            """;

    private final JdbcTemplate jdbcTemplate;

    public OutboxEventClaimService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public List<OutboxEventClaim> claimBatch(
            String publisherId,
            int batchSize,
            Duration leaseDuration
    ) {
        validatePublisherId(publisherId);

        if (batchSize <= 0 || batchSize > 1000) {
            throw new IllegalArgumentException(
                    "Batch size must be between 1 and 1000"
            );
        }

        if (leaseDuration == null
                || leaseDuration.isZero()
                || leaseDuration.isNegative()
                || leaseDuration.toMillis() <= 0) {
            throw new IllegalArgumentException(
                    "Lease duration must be positive"
            );
        }

        return jdbcTemplate.query(
                CLAIM_SQL,
                (rs, rowNum) -> mapClaim(rs),
                batchSize,
                publisherId,
                leaseDuration.toMillis()
        );
    }

    @Transactional
    public boolean acknowledge(
            UUID eventId,
            UUID claimToken
    ) {
        if (eventId == null || claimToken == null) {
            throw new IllegalArgumentException(
                    "Event ID and claim token are required"
            );
        }

        int updated = jdbcTemplate.update("""
                UPDATE outbox_events
                SET published_at = CURRENT_TIMESTAMP,
                    claimed_by = NULL,
                    claim_token = NULL,
                    locked_until = NULL,
                    last_error = NULL
                WHERE id = ?
                  AND claim_token = ?
                  AND locked_until > CURRENT_TIMESTAMP
                  AND published_at IS NULL
                  AND dead_lettered_at IS NULL
                """,
                eventId,
                claimToken
        );

        return updated == 1;
    }

    @Transactional
    public boolean recordFailure(
            UUID eventId,
            UUID claimToken,
            String error,
            Duration retryDelay
    ) {
        if (eventId == null || claimToken == null) {
            throw new IllegalArgumentException(
                    "Event ID and claim token are required"
            );
        }

        if (error == null || error.isBlank()) {
            throw new IllegalArgumentException(
                    "Failure reason is required"
            );
        }

        if (retryDelay == null
                || retryDelay.isZero()
                || retryDelay.isNegative()
                || retryDelay.toMillis() <= 0
                || retryDelay.compareTo(MAX_RETRY_DELAY) > 0) {
            throw new IllegalArgumentException(
                    "Retry delay must be positive and no greater than 15 minutes"
            );
        }

        String truncatedError = error.length() > 2000
                ? error.substring(0, 2000)
                : error;

        int updated = jdbcTemplate.update("""
                UPDATE outbox_events
                SET attempts = attempts + 1,
                    last_error = ?,
                    dead_lettered_at = CASE
                        WHEN attempts + 1 >= ?
                        THEN CURRENT_TIMESTAMP
                        ELSE NULL
                    END,
                    next_attempt_at = CASE
                        WHEN attempts + 1 >= ?
                        THEN next_attempt_at
                        ELSE CURRENT_TIMESTAMP
                            + (
                                LEAST(
                                    CAST(? AS NUMERIC),
                                    CAST(? AS NUMERIC)
                                        * POWER(2, LEAST(attempts, 20))
                                )::BIGINT
                                * INTERVAL '1 millisecond'
                            )
                    END,
                    claimed_by = NULL,
                    claim_token = NULL,
                    locked_until = NULL
                WHERE id = ?
                  AND claim_token = ?
                  AND locked_until > CURRENT_TIMESTAMP
                  AND published_at IS NULL
                  AND dead_lettered_at IS NULL
                """,
                truncatedError,
                MAX_ATTEMPTS,
                MAX_ATTEMPTS,
                MAX_RETRY_DELAY.toMillis(),
                retryDelay.toMillis(),
                eventId,
                claimToken
        );

        return updated == 1;
    }

    private void validatePublisherId(String publisherId) {
        if (publisherId == null || publisherId.isBlank()) {
            throw new IllegalArgumentException(
                    "Publisher ID is required"
            );
        }

        if (publisherId.length() > 100) {
            throw new IllegalArgumentException(
                    "Publisher ID must not exceed 100 characters"
            );
        }
    }

    private OutboxEventClaim mapClaim(ResultSet rs)
            throws SQLException {
        return new OutboxEventClaim(
                rs.getObject("id", UUID.class),
                rs.getString("aggregate_type"),
                rs.getLong("aggregate_id"),
                rs.getString("event_type"),
                rs.getString("payload"),
                rs.getObject("claim_token", UUID.class)
        );
    }
}
