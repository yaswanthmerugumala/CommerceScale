
ALTER TABLE app_users
    ADD COLUMN role VARCHAR(20) NOT NULL DEFAULT 'CUSTOMER';

ALTER TABLE app_users
    ADD CONSTRAINT chk_app_users_role
    CHECK (role IN ('CUSTOMER', 'ADMIN'));
