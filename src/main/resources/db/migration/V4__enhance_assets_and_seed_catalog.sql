-- SecureTrade V4: Enhance assets with precision rules, constraints, and simulated seed catalog

ALTER TABLE assets
    ADD COLUMN quantity_precision INTEGER NOT NULL DEFAULT 8
        CHECK (quantity_precision BETWEEN 0 AND 8),
    ADD COLUMN price_precision INTEGER NOT NULL DEFAULT 2
        CHECK (price_precision BETWEEN 0 AND 8),
    ADD COLUMN quote_currency_precision INTEGER NOT NULL DEFAULT 4
        CHECK (quote_currency_precision BETWEEN 0 AND 4),
    ADD COLUMN reference_price NUMERIC(20, 8)
        CHECK (reference_price IS NULL OR reference_price > 0),
    ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP;

ALTER TABLE assets
    ADD CONSTRAINT chk_assets_asset_type
        CHECK (asset_type IN ('EQUITY', 'ETF', 'CRYPTO', 'COMMODITY'));

ALTER TABLE assets
    ADD CONSTRAINT chk_assets_quote_currency
        CHECK (quote_currency ~ '^[A-Z]{3}$');

CREATE UNIQUE INDEX uq_assets_symbol_upper
    ON assets (UPPER(symbol));

CREATE INDEX idx_assets_active_type
    ON assets (is_active, asset_type, symbol);

-- Simulated trading asset catalog (reference prices are for simulation only, not live market feeds)
INSERT INTO assets (
    symbol,
    name,
    asset_type,
    quote_currency,
    quantity_precision,
    price_precision,
    quote_currency_precision,
    reference_price,
    is_active
) VALUES
    ('AAPL', 'Apple Inc. (Simulated)', 'EQUITY', 'USD', 4, 2, 4, 185.00000000, TRUE),
    ('MSFT', 'Microsoft Corp. (Simulated)', 'EQUITY', 'USD', 4, 2, 4, 420.00000000, TRUE),
    ('SPY', 'SPDR S&P 500 ETF (Simulated)', 'ETF', 'USD', 4, 2, 4, 510.00000000, TRUE),
    ('BTC', 'Bitcoin (Simulated)', 'CRYPTO', 'USD', 8, 2, 4, 65000.00000000, TRUE),
    ('ETH', 'Ethereum (Simulated)', 'CRYPTO', 'USD', 8, 2, 4, 3200.00000000, TRUE),
    ('XAU', 'Gold Spot Unit (Simulated)', 'COMMODITY', 'USD', 4, 4, 4, 2350.50000000, TRUE);
