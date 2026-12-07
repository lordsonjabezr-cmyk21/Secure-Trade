-- SecureTrade V5: Asset holdings, immutable holding ledger, order reservations, and order status history

CREATE TABLE asset_holdings (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES app_users(id),
    asset_id UUID NOT NULL REFERENCES assets(id),
    available_quantity NUMERIC(20, 8) NOT NULL DEFAULT 0
        CHECK (available_quantity >= 0),
    reserved_quantity NUMERIC(20, 8) NOT NULL DEFAULT 0
        CHECK (reserved_quantity >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_holding_user_asset UNIQUE (user_id, asset_id)
);

CREATE INDEX idx_asset_holdings_user
    ON asset_holdings (user_id);

CREATE TABLE asset_holding_transactions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    holding_id UUID NOT NULL REFERENCES asset_holdings(id),
    transaction_type VARCHAR(30) NOT NULL
        CHECK (transaction_type IN (
            'CREDIT',
            'DEBIT',
            'RESERVE',
            'RELEASE',
            'SETTLEMENT_DEBIT',
            'SETTLEMENT_CREDIT'
        )),
    quantity NUMERIC(20, 8) NOT NULL CHECK (quantity > 0),
    available_delta NUMERIC(20, 8) NOT NULL,
    reserved_delta NUMERIC(20, 8) NOT NULL,
    available_quantity_after NUMERIC(20, 8) NOT NULL CHECK (available_quantity_after >= 0),
    reserved_quantity_after NUMERIC(20, 8) NOT NULL CHECK (reserved_quantity_after >= 0),
    performed_by_user_id UUID REFERENCES app_users(id),
    reference_type VARCHAR(50),
    reference_id VARCHAR(100),
    idempotency_key VARCHAR(100),
    description VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_asset_holding_tx_holding_created
    ON asset_holding_transactions (holding_id, created_at DESC, id DESC);

CREATE UNIQUE INDEX uq_asset_holding_tx_idempotency
    ON asset_holding_transactions (holding_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

ALTER TABLE orders
    ADD COLUMN quote_currency CHAR(3) NOT NULL DEFAULT 'USD',
    ADD COLUMN filled_quantity NUMERIC(20, 8) NOT NULL DEFAULT 0
        CHECK (filled_quantity >= 0),
    ADD COLUMN max_quote_amount NUMERIC(20, 4)
        CHECK (max_quote_amount IS NULL OR max_quote_amount > 0),
    ADD COLUMN reserved_quote_amount NUMERIC(20, 4) NOT NULL DEFAULT 0
        CHECK (reserved_quote_amount >= 0),
    ADD COLUMN reserved_fee_amount NUMERIC(20, 4) NOT NULL DEFAULT 0
        CHECK (reserved_fee_amount >= 0),
    ADD COLUMN reserved_asset_quantity NUMERIC(20, 8) NOT NULL DEFAULT 0
        CHECK (reserved_asset_quantity >= 0),
    ADD COLUMN cancelled_at TIMESTAMPTZ,
    ADD COLUMN cancellation_reason VARCHAR(255);

ALTER TABLE orders
    ADD CONSTRAINT chk_orders_filled_lte_quantity
        CHECK (filled_quantity <= quantity);

ALTER TABLE orders
    ADD CONSTRAINT chk_orders_buy_market_protection
        CHECK (
            (side = 'BUY' AND order_type = 'MARKET' AND max_quote_amount IS NOT NULL AND max_quote_amount > 0)
            OR
            (NOT (side = 'BUY' AND order_type = 'MARKET') AND max_quote_amount IS NULL)
        );

CREATE TABLE order_status_history (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id UUID NOT NULL REFERENCES orders(id),
    from_status VARCHAR(20)
        CHECK (from_status IS NULL OR from_status IN (
            'PENDING', 'OPEN', 'PARTIALLY_FILLED',
            'FILLED', 'CANCELLED', 'REJECTED'
        )),
    to_status VARCHAR(20) NOT NULL
        CHECK (to_status IN (
            'PENDING', 'OPEN', 'PARTIALLY_FILLED',
            'FILLED', 'CANCELLED', 'REJECTED'
        )),
    reason VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_order_status_history_order_created
    ON order_status_history (order_id, created_at ASC, id ASC);
