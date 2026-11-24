
ALTER TABLE reservations
    ADD COLUMN expires_at TIMESTAMPTZ;

UPDATE reservations
SET expires_at = created_at + INTERVAL '15 minutes';

ALTER TABLE reservations
    ALTER COLUMN expires_at SET NOT NULL;

ALTER TABLE reservations
    DROP CONSTRAINT chk_reservations_status;

ALTER TABLE reservations
    ADD CONSTRAINT chk_reservations_status
    CHECK (status IN ('ACTIVE', 'RELEASED', 'FULFILLED', 'EXPIRED'));

CREATE INDEX idx_reservations_active_expiration
    ON reservations(expires_at)
    WHERE status = 'ACTIVE';
