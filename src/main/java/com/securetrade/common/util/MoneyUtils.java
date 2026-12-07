package com.securetrade.common.util;

import com.securetrade.common.exception.InvalidAmountException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.regex.Pattern;

public final class MoneyUtils {

    public static final int MONEY_SCALE = 4;
    public static final int MONEY_PRECISION = 20;
    public static final int MAX_INTEGER_DIGITS = MONEY_PRECISION - MONEY_SCALE;
    public static final RoundingMode ROUNDING_MODE = RoundingMode.HALF_UP;
    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.UNNECESSARY);

    private static final Pattern CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");

    private MoneyUtils() {
    }

    /**
     * Validates and normalizes a strictly positive monetary amount to 4 decimal places
     * without silent rounding.
     */
    public static BigDecimal normalizePositive(BigDecimal amount) {
        BigDecimal normalized = normalizeNonNegative(amount);
        if (normalized.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidAmountException("Amount must be greater than zero");
        }
        return normalized;
    }

    /**
     * Validates and normalizes a non-negative monetary amount to 4 decimal places
     * without silent rounding.
     */
    public static BigDecimal normalizeNonNegative(BigDecimal amount) {
        if (amount == null) {
            throw new InvalidAmountException("Amount must not be null");
        }

        BigDecimal stripped = amount.stripTrailingZeros();
        if (stripped.scale() > MONEY_SCALE) {
            throw new InvalidAmountException("Amount must not exceed 4 decimal places");
        }
        if (stripped.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidAmountException("Amount must not be negative");
        }

        BigDecimal scaled = stripped.setScale(MONEY_SCALE, RoundingMode.UNNECESSARY);
        int integerDigits = scaled.precision() - scaled.scale();
        if (integerDigits > MAX_INTEGER_DIGITS) {
            throw new InvalidAmountException("Amount exceeds maximum supported precision");
        }

        return scaled;
    }

    /**
     * Validates and normalizes an ISO-4217 style 3-letter uppercase currency code.
     */
    public static String normalizeCurrency(String currency) {
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("Currency must not be blank");
        }
        String normalized = currency.trim().toUpperCase(Locale.ROOT);
        if (!CURRENCY_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Currency must be a 3-letter alphabetic code");
        }
        return normalized;
    }

    /**
     * Scales a derived monetary calculation to 4 decimal places using HALF_UP rounding.
     */
    public static BigDecimal scale(BigDecimal value) {
        if (value == null) {
            throw new InvalidAmountException("Monetary value must not be null");
        }
        return value.setScale(MONEY_SCALE, ROUNDING_MODE);
    }
}
