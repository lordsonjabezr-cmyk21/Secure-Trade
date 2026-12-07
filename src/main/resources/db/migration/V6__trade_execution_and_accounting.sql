-- SecureTrade V6: Trade execution, bilateral trades, double-entry accounting journal, and durable matching jobs

ALTER TABLE orders
    ADD COLUMN cumulative_quote_amount NUMERIC(20, 4) NOT NULL DEFAULT 0
        CHECK (cumulative_quote_amount >= 0),
    ADD COLUMN cumulative_fee_amount NUMERIC(20, 4) NOT NULL DEFAULT 0
        CHECK (cumulative_fee_amount >= 0);

CREATE INDEX idx_orders_book_match
    ON orders (asset_id, side, order_type, status, limit_price, created_at, id);

CREATE TABLE matching_jobs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id UUID NOT NULL UNIQUE REFERENCES orders(id),
    asset_id UUID NOT NULL REFERENCES assets(id),
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'PROCESSING', 'RETRY_WAIT', 'COMPLETED', 'FAILED')),
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    max_attempts INTEGER NOT NULL DEFAULT 5 CHECK (max_attempts > 0),
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    locked_at TIMESTAMPTZ,
    last_error VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_matching_jobs_poll
    ON matching_jobs (status, next_attempt_at, created_at);

CREATE TABLE trades (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    asset_id UUID NOT NULL REFERENCES assets(id),
    buy_order_id UUID NOT NULL REFERENCES orders(id),
    sell_order_id UUID NOT NULL REFERENCES orders(id),
    buyer_user_id UUID NOT NULL REFERENCES app_users(id),
    seller_user_id UUID NOT NULL REFERENCES app_users(id),
    taker_order_id UUID NOT NULL REFERENCES orders(id),
    maker_order_id UUID NOT NULL REFERENCES orders(id),
    execution_price NUMERIC(20, 8) NOT NULL CHECK (execution_price > 0),
    executed_quantity NUMERIC(20, 8) NOT NULL CHECK (executed_quantity > 0),
    quote_amount NUMERIC(20, 4) NOT NULL CHECK (quote_amount > 0),
    quote_currency CHAR(3) NOT NULL DEFAULT 'USD',
    buyer_fee_amount NUMERIC(20, 4) NOT NULL DEFAULT 0 CHECK (buyer_fee_amount >= 0),
    seller_fee_amount NUMERIC(20, 4) NOT NULL DEFAULT 0 CHECK (seller_fee_amount >= 0),
    executed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_trades_no_self_trade CHECK (buyer_user_id <> seller_user_id),
    CONSTRAINT chk_trades_distinct_orders CHECK (buy_order_id <> sell_order_id)
);

CREATE INDEX idx_trades_asset_executed
    ON trades (asset_id, executed_at DESC, id DESC);

CREATE INDEX idx_trades_buyer_executed
    ON trades (buyer_user_id, executed_at DESC, id DESC);

CREATE INDEX idx_trades_seller_executed
    ON trades (seller_user_id, executed_at DESC, id DESC);

ALTER TABLE trade_executions
    ADD COLUMN trade_id UUID NOT NULL REFERENCES trades(id),
    ADD COLUMN user_id UUID NOT NULL REFERENCES app_users(id),
    ADD COLUMN side VARCHAR(4) NOT NULL CHECK (side IN ('BUY', 'SELL')),
    ADD COLUMN quote_amount NUMERIC(20, 4) NOT NULL CHECK (quote_amount > 0),
    ADD COLUMN fee_amount NUMERIC(20, 4) NOT NULL DEFAULT 0 CHECK (fee_amount >= 0);

ALTER TABLE trade_executions
    ADD CONSTRAINT uq_trade_executions_trade_order UNIQUE (trade_id, order_id);

CREATE INDEX idx_executions_trade
    ON trade_executions (trade_id);

CREATE INDEX idx_executions_user_executed
    ON trade_executions (user_id, executed_at DESC);

CREATE TABLE accounting_journal_entries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    trade_id UUID NOT NULL REFERENCES trades(id),
    account_type VARCHAR(40) NOT NULL
        CHECK (account_type IN (
            'USER_WALLET_RESERVED',
            'USER_WALLET_AVAILABLE',
            'USER_HOLDING_RESERVED',
            'USER_HOLDING_AVAILABLE',
            'PLATFORM_FEE_REVENUE'
        )),
    user_id UUID REFERENCES app_users(id),
    instrument_code VARCHAR(20) NOT NULL,
    entry_side VARCHAR(6) NOT NULL CHECK (entry_side IN ('DEBIT', 'CREDIT')),
    amount NUMERIC(20, 8) NOT NULL CHECK (amount > 0),
    category VARCHAR(40) NOT NULL
        CHECK (category IN (
            'PRINCIPAL_SETTLEMENT',
            'BUYER_FEE',
            'SELLER_FEE',
            'ASSET_DELIVERY',
            'RESERVATION_RELEASE'
        )),
    reference_order_id UUID REFERENCES orders(id),
    description VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_journal_trade
    ON accounting_journal_entries (trade_id);

CREATE INDEX idx_journal_user_instrument
    ON accounting_journal_entries (user_id, instrument_code, created_at DESC);
