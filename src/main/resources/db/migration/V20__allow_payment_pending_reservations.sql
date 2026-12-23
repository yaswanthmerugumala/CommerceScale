ALTER TABLE reservations
    DROP CONSTRAINT chk_reservations_status;

ALTER TABLE reservations
    ADD CONSTRAINT chk_reservations_status
    CHECK (
        status IN (
            'ACTIVE',
            'PAYMENT_PENDING',
            'RELEASED',
            'FULFILLED',
            'EXPIRED'
        )
    );