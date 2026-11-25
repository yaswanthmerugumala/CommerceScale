
package com.commercescale.notification.service;

import com.commercescale.notification.dto.NotificationClaim;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Service
public class NotificationClaimService {

    private final JdbcTemplate jdbcTemplate;

    public NotificationClaimService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public List<NotificationClaim> claimBatch(
            String workerId,
            int batchSize,
            Duration leaseDuration
    ) {
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("Worker ID must not be blank");
        }

        if (workerId.length() > 100) {
            throw new IllegalArgumentException("Worker ID must not exceed 100 characters");
        }

        if (batchSize < 1 || batchSize > 1000) {
            throw new IllegalArgumentException("Batch size must be between 1 and 1000");
        }

        long leaseMillis = requirePositiveMillis(
                leaseDuration,
                "Lease duration must be positive"
        );

        return jdbcTemplate.query("""
                WITH candidates AS (
                    SELECT id
                    FROM notification_inbox
                    WHERE (
                        status = 'RECEIVED'
                        AND next_attempt_at <= statement_timestamp()
                    )
                    OR (
                        status = 'PROCESSING'
                        AND locked_until <= statement_timestamp()
                    )
                    ORDER BY received_at, id
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE notification_inbox AS inbox
                SET status = 'PROCESSING',
                    claimed_by = ?,
                    claim_token = gen_random_uuid(),
                    locked_until = statement_timestamp()
                        + (?::double precision * INTERVAL '1 millisecond')
                FROM candidates
                WHERE inbox.id = candidates.id
                RETURNING inbox.event_id, inbox.claim_token
                """,
                (resultSet, rowNumber) -> new NotificationClaim(
                        resultSet.getObject("event_id", UUID.class),
                        resultSet.getObject("claim_token", UUID.class)
                ),
                batchSize,
                workerId,
                leaseMillis
        );
    }

    @Transactional(readOnly = true)
    public boolean isClaimValid(UUID eventId, UUID claimToken) {
        validateClaim(eventId, claimToken);

        Boolean valid = jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM notification_inbox
                    WHERE event_id = ?
                      AND status = 'PROCESSING'
                      AND claim_token = ?
                      AND locked_until > statement_timestamp()
                )
                """,
                Boolean.class,
                eventId,
                claimToken
        );

        return Boolean.TRUE.equals(valid);
    }

    @Transactional
    public boolean acknowledge(UUID eventId, UUID claimToken) {
        validateClaim(eventId, claimToken);

        int updated = jdbcTemplate.update("""
                UPDATE notification_inbox
                SET status = 'PROCESSED',
                    processed_at = statement_timestamp(),
                    last_error = NULL,
                    claimed_by = NULL,
                    claim_token = NULL,
                    locked_until = NULL
                WHERE event_id = ?
                  AND status = 'PROCESSING'
                  AND claim_token = ?
                  AND locked_until > statement_timestamp()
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
            Duration retryDelay,
            int maxAttempts
    ) {
        validateClaim(eventId, claimToken);

        if (error == null || maxAttempts < 1) {
            throw new IllegalArgumentException("Invalid failure details");
        }

        long retryMillis = requirePositiveMillis(
                retryDelay,
                "Retry delay must be positive"
        );

        String safeError = error.length() > 2000
                ? error.substring(0, 2000)
                : error;

        int updated = jdbcTemplate.update("""
                UPDATE notification_inbox
                SET attempts = attempts + 1,
                    status = CASE
                        WHEN attempts + 1 >= ? THEN 'FAILED'
                        ELSE 'RECEIVED'
                    END,
                    next_attempt_at = statement_timestamp()
                        + (?::double precision * INTERVAL '1 millisecond'),
                    last_error = ?,
                    claimed_by = NULL,
                    claim_token = NULL,
                    locked_until = NULL
                WHERE event_id = ?
                  AND status = 'PROCESSING'
                  AND claim_token = ?
                  AND locked_until > statement_timestamp()
                """,
                maxAttempts,
                retryMillis,
                safeError,
                eventId,
                claimToken
        );

        return updated == 1;
    }

    @Transactional
    public boolean retryFailedNotification(UUID eventId) {
        if (eventId == null) {
            throw new IllegalArgumentException("Event ID is required");
        }

        int updated = jdbcTemplate.update("""
                UPDATE notification_inbox
                SET status = 'RECEIVED',
                    next_attempt_at = statement_timestamp(),
                    claimed_by = NULL,
                    claim_token = NULL,
                    locked_until = NULL
                WHERE event_id = ?
                  AND status = 'FAILED'
                """,
                eventId
        );

        return updated == 1;
    }

    private long requirePositiveMillis(Duration duration, String message) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(message);
        }

        try {
            long millis = duration.toMillis();

            if (millis < 1) {
                throw new IllegalArgumentException(message);
            }

            return millis;
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(message, exception);
        }
    }

    private void validateClaim(UUID eventId, UUID claimToken) {
        if (eventId == null || claimToken == null) {
            throw new IllegalArgumentException(
                    "Event ID and claim token are required"
            );
        }
    }
}
