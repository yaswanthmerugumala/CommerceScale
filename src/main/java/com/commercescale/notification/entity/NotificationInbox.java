
package com.commercescale.notification.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notification_inbox")
public class NotificationInbox {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false, unique = true)
    private UUID eventId;

    @Column(name = "event_type", nullable = false, length = 100)
    private String eventType;

    @Column(name = "aggregate_type", nullable = false, length = 50)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false)
    private Long aggregateId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private JsonNode payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private NotificationStatus status;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    @Column(name = "last_error", length = 2000)
    private String lastError;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "claimed_by", length = 100)
    private String claimedBy;

    @Column(name = "claim_token")
    private UUID claimToken;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    protected NotificationInbox() {
    }

    public NotificationInbox(
            UUID eventId,
            String eventType,
            String aggregateType,
            Long aggregateId,
            JsonNode payload
    ) {
        this.eventId = eventId;
        this.eventType = eventType;
        this.aggregateType = aggregateType;
        this.aggregateId = aggregateId;
        this.payload = payload;
        this.status = NotificationStatus.RECEIVED;
        this.attempts = 0;
        this.receivedAt = Instant.now();
        this.nextAttemptAt = this.receivedAt;
    }

    public void claim(String workerId, UUID token, Instant leaseUntil) {
        if (workerId == null || workerId.isBlank()
                || token == null || leaseUntil == null) {
            throw new IllegalArgumentException("Invalid notification lease");
        }

        if (status == NotificationStatus.PROCESSED
                || status == NotificationStatus.FAILED) {
            throw new IllegalStateException("Notification is not claimable");
        }

        this.status = NotificationStatus.PROCESSING;
        this.claimedBy = workerId;
        this.claimToken = token;
        this.lockedUntil = leaseUntil;
    }

    public void markProcessed(UUID token) {
        verifyClaim(token);

        this.status = NotificationStatus.PROCESSED;
        this.processedAt = Instant.now();
        this.lastError = null;
        clearLease();
    }

    public void recordFailure(UUID token, String error, Instant retryAt, int maxAttempts) {
        verifyClaim(token);

        if (error == null || retryAt == null || maxAttempts < 1) {
            throw new IllegalArgumentException("Invalid notification failure details");
        }

        this.attempts++;
        this.lastError = error.length() > 2000
                ? error.substring(0, 2000)
                : error;

        clearLease();

        if (this.attempts >= maxAttempts) {
            this.status = NotificationStatus.FAILED;
        } else {
            this.status = NotificationStatus.RECEIVED;
            this.nextAttemptAt = retryAt;
        }
    }

    public boolean isLeaseExpired(Instant now) {
        return status == NotificationStatus.PROCESSING
                && lockedUntil != null
                && !lockedUntil.isAfter(now);
    }

    private void verifyClaim(UUID token) {
        if (token == null || !token.equals(this.claimToken)) {
            throw new IllegalStateException("Notification claim is no longer valid");
        }
    }

    private void clearLease() {
        this.claimedBy = null;
        this.claimToken = null;
        this.lockedUntil = null;
    }

    public Long getId() {
        return id;
    }

    public UUID getEventId() {
        return eventId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getAggregateType() {
        return aggregateType;
    }

    public Long getAggregateId() {
        return aggregateId;
    }

    public JsonNode getPayload() {
        return payload;
    }

    public NotificationStatus getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }

    public String getLastError() {
        return lastError;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public String getClaimedBy() {
        return claimedBy;
    }

    public UUID getClaimToken() {
        return claimToken;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }
}
