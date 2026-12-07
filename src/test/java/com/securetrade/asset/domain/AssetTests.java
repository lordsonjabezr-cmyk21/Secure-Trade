package com.securetrade.asset.domain;

import com.securetrade.common.exception.AssetInactiveException;
import com.securetrade.common.exception.InvalidAmountException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class AssetTests {

    @Test
    @DisplayName("Asset distinguishes quantity, price, and quote currency precisions")
    void assetEnforcesDistinctPrecisions() {
        Asset crypto = new Asset(
                "sol",
                "Solana (Simulated)",
                AssetType.CRYPTO,
                "usd",
                8,
                2,
                4,
                new BigDecimal("145.50"),
                true
        );

        assertEquals("SOL", crypto.getSymbol());
        assertEquals("USD", crypto.getQuoteCurrency());
        assertEquals(8, crypto.getQuantityPrecision());
        assertEquals(2, crypto.getPricePrecision());
        assertEquals(4, crypto.getQuoteCurrencyPrecision());
        assertEquals(new BigDecimal("145.50"), crypto.getReferencePrice());

        assertEquals(new BigDecimal("0.12345678"), crypto.normalizeOrderQuantity(new BigDecimal("0.12345678")));
        assertEquals(new BigDecimal("145.50"), crypto.normalizeOrderPrice(new BigDecimal("145.5")));

        assertThrows(InvalidAmountException.class, () -> crypto.normalizeOrderPrice(new BigDecimal("145.555")));
        assertThrows(InvalidAmountException.class, () -> crypto.normalizeOrderQuantity(new BigDecimal("0.123456789")));
    }

    @Test
    @DisplayName("Invalid precision bounds and mismatched reference price precision are rejected")
    void rejectsInvalidPrecisions() {
        assertThrows(IllegalArgumentException.class, () ->
                new Asset("TEST", "Test Asset", AssetType.EQUITY, "USD", -1, 2, 4, null, true));
        assertThrows(IllegalArgumentException.class, () ->
                new Asset("TEST", "Test Asset", AssetType.EQUITY, "USD", 9, 2, 4, null, true));
        assertThrows(IllegalArgumentException.class, () ->
                new Asset("TEST", "Test Asset", AssetType.EQUITY, "USD", 4, -1, 4, null, true));
        assertThrows(IllegalArgumentException.class, () ->
                new Asset("TEST", "Test Asset", AssetType.EQUITY, "USD", 4, 9, 4, null, true));
        assertThrows(IllegalArgumentException.class, () ->
                new Asset("TEST", "Test Asset", AssetType.EQUITY, "USD", 4, 2, -1, null, true));
        assertThrows(IllegalArgumentException.class, () ->
                new Asset("TEST", "Test Asset", AssetType.EQUITY, "USD", 4, 2, 5, null, true));
        assertThrows(InvalidAmountException.class, () ->
                new Asset("TEST", "Test Asset", AssetType.EQUITY, "USD", 4, 2, 4, new BigDecimal("10.123"), true));
    }

    @Test
    @DisplayName("Inactive asset fails tradable check")
    void inactiveAssetRejectsTrading() {
        Asset asset = new Asset("OLD", "Old Asset", AssetType.EQUITY, "USD", 2, 2, 4, null, false);
        assertThrows(AssetInactiveException.class, asset::requireTradable);

        asset.changeActiveStatus(true);
        assertDoesNotThrow(asset::requireTradable);
    }

    @Test
    @DisplayName("Symbol normalization rejects invalid symbols")
    void symbolNormalizationValidatesFormat() {
        assertEquals("BRK.B", Asset.normalizeSymbol(" brk.b "));
        assertThrows(IllegalArgumentException.class, () -> Asset.normalizeSymbol(null));
        assertThrows(IllegalArgumentException.class, () -> Asset.normalizeSymbol("  "));
        assertThrows(IllegalArgumentException.class, () -> Asset.normalizeSymbol("1ABC"));
        assertThrows(IllegalArgumentException.class, () -> Asset.normalizeSymbol("ABC$"));
        assertThrows(IllegalArgumentException.class, () -> Asset.normalizeSymbol("A".repeat(21)));
    }
}
