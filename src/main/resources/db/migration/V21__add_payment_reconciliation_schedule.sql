ALTER TABLE payments
    ADD COLUMN next_reconciliation_at TIMESTAMPTZ NOT NULL
    DEFAULT CURRENT_TIMESTAMP;

CREATE INDEX idx_payments_reconciliation_due
    ON payments (status, next_reconciliation_at, created_at);
