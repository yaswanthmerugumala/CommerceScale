
ALTER TABLE payments
    ADD COLUMN reconciliation_claim_token VARCHAR(36),
    ADD COLUMN reconciliation_lease_until TIMESTAMPTZ;

CREATE INDEX idx_payments_reconciliation_claim
    ON payments (
        status,
        next_reconciliation_at,
        reconciliation_lease_until
    )
    WHERE status = 'PENDING';
