package com.securetrade.common.util;

import com.securetrade.common.exception.InvalidAmountException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class MoneyUtilsTests {

    @Test
    @DisplayName("normalizePositive accepts valid positive amounts and normalizes scale to 4")
    void normalizePositiveAcceptsValidAmounts() {
        assertEquals(new BigDecimal("100.0000"), MoneyUtils.normalizePositive(new BigDecimal("100")));
        assertEquals(new BigDecimal("0.0001"), MoneyUtils.normalizePositive(new BigDecimal("0.0001")));
        assertEquals(new BigDecimal("12.3400"), MoneyUtils.normalizePositive(new BigDecimal("12.340000")));
        assertEquals(
                new BigDecimal("9999999999999999.9999"),
                MoneyUtils.normalizePositive(new BigDecimal("9999999999999999.9999"))
        );
    }

    @Test
    @DisplayName("normalizePositive rejects null, zero, negative, excessive scale, and excessive precision")
    void normalizePositiveRejectsInvalidAmounts() {
        assertThrows(InvalidAmountException.class, () -> MoneyUtils.normalizePositive(null));
        assertThrows(InvalidAmountException.class, () -> MoneyUtils.normalizePositive(BigDecimal.ZERO));
        assertThrows(InvalidAmountException.class, () -> MoneyUtils.normalizePositive(new BigDecimal("-0.0001")));
        assertThrows(InvalidAmountException.class, () -> MoneyUtils.normalizePositive(new BigDecimal("1.00001")));
        assertThrows(InvalidAmountException.class, () ->
                MoneyUtils.normalizePositive(new BigDecimal("10000000000000000.0000")));
    }

    @Test
    @DisplayName("normalizeNonNegative accepts zero and rejects negative or >4 decimals")
    void normalizeNonNegativeValidation() {
        assertEquals(MoneyUtils.ZERO, MoneyUtils.normalizeNonNegative(BigDecimal.ZERO));
        assertEquals(new BigDecimal("5.5000"), MoneyUtils.normalizeNonNegative(new BigDecimal("5.5")));
        assertThrows(InvalidAmountException.class, () -> MoneyUtils.normalizeNonNegative(new BigDecimal("-1")));
        assertThrows(InvalidAmountException.class, () -> MoneyUtils.normalizeNonNegative(new BigDecimal("0.12345")));
    }

    @Test
    @DisplayName("normalizeCurrency normalizes valid 3-letter codes and rejects invalid inputs")
    void normalizeCurrencyValidation() {
        assertEquals("USD", MoneyUtils.normalizeCurrency(" usd "));
        assertEquals("EUR", MoneyUtils.normalizeCurrency("Eur"));

        assertThrows(IllegalArgumentException.class, () -> MoneyUtils.normalizeCurrency(null));
        assertThrows(IllegalArgumentException.class, () -> MoneyUtils.normalizeCurrency("   "));
        assertThrows(IllegalArgumentException.class, () -> MoneyUtils.normalizeCurrency("US"));
        assertThrows(IllegalArgumentException.class, () -> MoneyUtils.normalizeCurrency("USDD"));
        assertThrows(IllegalArgumentException.class, () -> MoneyUtils.normalizeCurrency("123"));
        assertThrows(IllegalArgumentException.class, () -> MoneyUtils.normalizeCurrency("U$D"));
    }

    @Test
    @DisplayName("scale applies HALF_UP rounding to 4 decimal places")
    void scaleAppliesHalfUp() {
        assertEquals(new BigDecimal("10.1235"), MoneyUtils.scale(new BigDecimal("10.12345")));
        assertEquals(new BigDecimal("10.1234"), MoneyUtils.scale(new BigDecimal("10.12344")));
        assertThrows(InvalidAmountException.class, () -> MoneyUtils.scale(null));
    }
}
