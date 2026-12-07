package com.securetrade.holding.domain;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.domain.AssetType;
import com.securetrade.common.exception.InsufficientFundsException;
import com.securetrade.common.exception.InvalidAmountException;
import com.securetrade.identity.domain.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class AssetHoldingTests {

    private AssetHolding createHolding() {
        User user = new User("seller@example.com", "hash", "Seller");
        Asset asset = new Asset("BTC", "Bitcoin", AssetType.CRYPTO, "USD", 8, 2, 4, new BigDecimal("65000.00"), true);
        return new AssetHolding(user, asset);
    }

    @Test
    @DisplayName("Credit, reserve, and release preserve total = available + reserved invariant")
    void holdingTransitionsPreserveTotalQuantityInvariant() {
        AssetHolding holding = createHolding();

        holding.credit(new BigDecimal("2.50000000"));
        assertEquals(new BigDecimal("2.50000000"), holding.getAvailableQuantity());
        assertEquals(AssetHolding.ZERO, holding.getReservedQuantity());
        assertEquals(new BigDecimal("2.50000000"), holding.getTotalQuantity());

        holding.reserve(new BigDecimal("1.12500000"));
        assertEquals(new BigDecimal("1.37500000"), holding.getAvailableQuantity());
        assertEquals(new BigDecimal("1.12500000"), holding.getReservedQuantity());
        assertEquals(new BigDecimal("2.50000000"), holding.getTotalQuantity());

        assertThrows(InsufficientFundsException.class, () -> holding.reserve(new BigDecimal("1.37500001")));

        holding.release(new BigDecimal("0.50000000"));
        assertEquals(new BigDecimal("1.87500000"), holding.getAvailableQuantity());
        assertEquals(new BigDecimal("0.62500000"), holding.getReservedQuantity());
        assertEquals(new BigDecimal("2.50000000"), holding.getTotalQuantity());
    }

    @Test
    @DisplayName("Rejects over-release and invalid zero, negative, or >8 decimal quantities")
    void rejectsInvalidQuantitiesAndOverRelease() {
        AssetHolding holding = createHolding();
        holding.credit(new BigDecimal("1.0"));
        holding.reserve(new BigDecimal("0.4"));

        assertThrows(InsufficientFundsException.class, () -> holding.release(new BigDecimal("0.5")));
        assertThrows(InvalidAmountException.class, () -> holding.credit(BigDecimal.ZERO));
        assertThrows(InvalidAmountException.class, () -> holding.credit(new BigDecimal("-1")));
        assertThrows(InvalidAmountException.class, () -> holding.credit(new BigDecimal("0.123456789")));
        assertThrows(InvalidAmountException.class, () -> holding.reserve(null));
    }
}
