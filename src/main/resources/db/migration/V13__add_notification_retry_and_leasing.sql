
ALTER TABLE notification_inbox
    DROP CONSTRAINT chk_notification_inbox_status;

ALTER TABLE notification_inbox
    ADD CONSTRAINT chk_notification_inbox_status
    CHECK (status IN ('RECEIVED', 'PROCESSING', 'PROCESSED', 'FAILED'));

ALTER TABLE notification_inbox
    ADD COLUMN next_attempt_at TIMESTAMPTZ NOT NULL
        DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN claimed_by VARCHAR(100),
    ADD COLUMN claim_token UUID,
    ADD COLUMN locked_until TIMESTAMPTZ;

ALTER TABLE notification_inbox
    ADD CONSTRAINT chk_notification_inbox_lease
    CHECK (
        (claimed_by IS NULL AND claim_token IS NULL AND locked_until IS NULL)
        OR
        (claimed_by IS NOT NULL AND claim_token IS NOT NULL AND locked_until IS NOT NULL)
    );

DROP INDEX idx_notification_inbox_pending;

CREATE INDEX idx_notification_inbox_pending
    ON notification_inbox(next_attempt_at, received_at)
    WHERE status IN ('RECEIVED', 'FAILED');

CREATE INDEX idx_notification_inbox_expired_leases
    ON notification_inbox(locked_until)
    WHERE status = 'PROCESSING';
