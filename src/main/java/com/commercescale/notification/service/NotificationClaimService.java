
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

    private static final int MAX_ALLOWED_ATTEMPTS = 5;
    private static final Duration MAX_RETRY_DELAY = Duration.ofMinutes(15);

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
            throw new IllegalArgumentException(
                    "Worker ID must not exceed 100 characters"
            );
        }

        if (batchSize < 1 || batchSize > 1000) {
            throw new IllegalArgumentException(
                    "Batch size must be between 1 and 1000"
            );
        }

        long leaseMillis = requirePositiveMillis(
                leaseDuration,
                "Lease duration must be positive"
        );

        return jdbcTemplate.query("""
                WITH candidates AS (
                    SELECT id, status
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
                ),
                updated AS (
                    UPDATE notification_inbox AS inbox
                    SET attempts = CASE
                            WHEN candidates.status = 'PROCESSING'
                            THEN inbox.attempts + 1
                            ELSE inbox.attempts
                        END,
                        status = CASE
                            WHEN candidates.status = 'PROCESSING'
                                 AND inbox.attempts + 1 >= ?
                            THEN 'FAILED'
                            ELSE 'PROCESSING'
                        END,
                        last_error = CASE
                            WHEN candidates.status = 'PROCESSING'
                            THEN 'Previous worker lease expired before completion'
                            ELSE inbox.last_error
                        END,
                        claimed_by = CASE
                            WHEN candidates.status = 'PROCESSING'
                                 AND inbox.attempts + 1 >= ?
                            THEN NULL
                            ELSE ?
                        END,
                        claim_token = CASE
                            WHEN candidates.status = 'PROCESSING'
                                 AND inbox.attempts + 1 >= ?
                            THEN NULL
                            ELSE gen_random_uuid()
                        END,
                        locked_until = CASE
                            WHEN candidates.status = 'PROCESSING'
                                 AND inbox.attempts + 1 >= ?
                            THEN NULL
                            ELSE statement_timestamp()
                                + (?::double precision * INTERVAL '1 millisecond')
                        END
                    FROM candidates
                    WHERE inbox.id = candidates.id
                    RETURNING
                        inbox.event_id,
                        inbox.claim_token,
                        inbox.status
                )
                SELECT event_id, claim_token
                FROM updated
                WHERE status = 'PROCESSING'
                """,
                (resultSet, rowNumber) -> new NotificationClaim(
                        resultSet.getObject("event_id", UUID.class),
                        resultSet.getObject("claim_token", UUID.class)
                ),
                batchSize,
                MAX_ALLOWED_ATTEMPTS,
                MAX_ALLOWED_ATTEMPTS,
                workerId,
                MAX_ALLOWED_ATTEMPTS,
                MAX_ALLOWED_ATTEMPTS,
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

        if (error == null || error.isBlank()
                || maxAttempts < 1
                || maxAttempts > MAX_ALLOWED_ATTEMPTS) {
            throw new IllegalArgumentException("Invalid failure details");
        }

        if (retryDelay == null
                || retryDelay.isNegative()
                || retryDelay.isZero()
                || retryDelay.compareTo(MAX_RETRY_DELAY) > 0) {
            throw new IllegalArgumentException(
                    "Retry delay must be positive and no greater than 15 minutes"
            );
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

    private long requirePositiveMillis(
            Duration duration,
            String message
    ) {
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
