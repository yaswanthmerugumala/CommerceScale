
ALTER TABLE outbox_events
    ADD COLUMN claimed_by VARCHAR(100),
    ADD COLUMN claim_token UUID,
    ADD COLUMN locked_until TIMESTAMPTZ;

ALTER TABLE outbox_events
    ADD CONSTRAINT chk_outbox_claim_fields_consistent
    CHECK (
        (
            claimed_by IS NULL
            AND claim_token IS NULL
            AND locked_until IS NULL
        )
        OR
        (
            claimed_by IS NOT NULL
            AND claim_token IS NOT NULL
            AND locked_until IS NOT NULL
        )
    );

CREATE INDEX idx_outbox_events_lease_expiry
    ON outbox_events(locked_until)
    WHERE published_at IS NULL
      AND locked_until IS NOT NULL;
