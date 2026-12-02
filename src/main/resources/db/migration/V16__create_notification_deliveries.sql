
CREATE TABLE notification_deliveries (
    event_id UUID PRIMARY KEY,
    recipient VARCHAR(320) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    message TEXT NOT NULL,
    delivered_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_notification_deliveries_recipient
        CHECK (LENGTH(TRIM(recipient)) > 0),

    CONSTRAINT chk_notification_deliveries_subject
        CHECK (LENGTH(TRIM(subject)) > 0),

    CONSTRAINT chk_notification_deliveries_message
        CHECK (LENGTH(TRIM(message)) > 0)
);

CREATE INDEX idx_notification_deliveries_delivered_at
    ON notification_deliveries(delivered_at);
