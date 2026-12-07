
-- SecureTrade V2: Add server-controlled user roles

ALTER TABLE app_users
ADD COLUMN role VARCHAR(20) NOT NULL DEFAULT 'USER';

ALTER TABLE app_users
ADD CONSTRAINT chk_app_users_role
CHECK (role IN ('USER', 'ADMIN'));
