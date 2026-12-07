
-- SecureTrade V1: Initial database schema

CREATE TABLE app_users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email VARCHAR(320) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(120) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'SUSPENDED', 'DISABLED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX uq_app_users_email_lower
    ON app_users (LOWER(email));

CREATE TABLE wallets (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES app_users(id),
    currency CHAR(3) NOT NULL,
    available_balance NUMERIC(20, 4) NOT NULL DEFAULT 0
        CHECK (available_balance >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_wallet_user_currency UNIQUE (user_id, currency)
);

CREATE TABLE assets (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    symbol VARCHAR(20) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    asset_type VARCHAR(30) NOT NULL,
    quote_currency CHAR(3) NOT NULL DEFAULT 'USD',
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE orders (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES app_users(id),
    asset_id UUID NOT NULL REFERENCES assets(id),
    side VARCHAR(4) NOT NULL CHECK (side IN ('BUY', 'SELL')),
    order_type VARCHAR(10) NOT NULL
        CHECK (order_type IN ('MARKET', 'LIMIT')),
    quantity NUMERIC(20, 8) NOT NULL CHECK (quantity > 0),
    limit_price NUMERIC(20, 8),
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN (
            'PENDING', 'OPEN', 'PARTIALLY_FILLED',
            'FILLED', 'CANCELLED', 'REJECTED'
        )),
    idempotency_key VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_limit_order_price
        CHECK (
            (order_type = 'LIMIT' AND limit_price IS NOT NULL AND limit_price > 0)
            OR
            (order_type = 'MARKET' AND limit_price IS NULL)
        ),
    CONSTRAINT uq_orders_user_idempotency
        UNIQUE (user_id, idempotency_key)
);

CREATE INDEX idx_orders_user_created
    ON orders (user_id, created_at DESC);

CREATE INDEX idx_orders_status
    ON orders (status);

CREATE TABLE trade_executions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id UUID NOT NULL REFERENCES orders(id),
    executed_quantity NUMERIC(20, 8) NOT NULL
        CHECK (executed_quantity > 0),
    execution_price NUMERIC(20, 8) NOT NULL
        CHECK (execution_price > 0),
    executed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_executions_order
    ON trade_executions (order_id);

CREATE TABLE audit_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_user_id UUID REFERENCES app_users(id),
    action VARCHAR(100) NOT NULL,
    resource_type VARCHAR(100) NOT NULL,
    resource_id VARCHAR(100),
    source_ip INET,
    user_agent TEXT,
    details JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_audit_actor_created
    ON audit_events (actor_user_id, created_at DESC);

CREATE INDEX idx_audit_resource
    ON audit_events (resource_type, resource_id);
