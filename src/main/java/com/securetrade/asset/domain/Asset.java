package com.securetrade.asset.domain;

import com.securetrade.common.exception.AssetInactiveException;
import com.securetrade.common.exception.InvalidAmountException;
import com.securetrade.common.util.MoneyUtils;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

@Entity
@Table(name = "assets")
public class Asset {

    public static final int MAX_ORDER_DECIMAL_PRECISION = 8;
    public static final int MAX_CURRENCY_DECIMAL_PRECISION = MoneyUtils.MONEY_SCALE;
    public static final int ORDER_COLUMN_PRECISION = 20;
    public static final int ORDER_COLUMN_MAX_INTEGER_DIGITS = ORDER_COLUMN_PRECISION - MAX_ORDER_DECIMAL_PRECISION;

    private static final Pattern SYMBOL_PATTERN = Pattern.compile("^[A-Z][A-Z0-9._-]{0,19}$");

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 20, unique = true, updatable = false)
    private String symbol;

    @Column(nullable = false, length = 120)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "asset_type", nullable = false, length = 30)
    private AssetType assetType;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "quote_currency", nullable = false, length = 3, columnDefinition = "CHAR(3)")
    private String quoteCurrency = "USD";

    @Column(name = "quantity_precision", nullable = false)
    private int quantityPrecision;

    @Column(name = "price_precision", nullable = false)
    private int pricePrecision;

    @Column(name = "quote_currency_precision", nullable = false)
    private int quoteCurrencyPrecision;

    @Column(name = "reference_price", precision = 20, scale = 8)
    private BigDecimal referencePrice;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Asset() {
    }

    public Asset(
            String symbol,
            String name,
            AssetType assetType,
            String quoteCurrency,
            int quantityPrecision,
            int pricePrecision,
            int quoteCurrencyPrecision,
            BigDecimal referencePrice,
            boolean active
    ) {
        this.symbol = normalizeSymbol(symbol);
        this.name = normalizeName(name);
        this.assetType = Objects.requireNonNull(assetType, "Asset type must not be null");
        this.quoteCurrency = MoneyUtils.normalizeCurrency(quoteCurrency);
        validatePrecisions(quantityPrecision, pricePrecision, quoteCurrencyPrecision);
        this.quantityPrecision = quantityPrecision;
        this.pricePrecision = pricePrecision;
        this.quoteCurrencyPrecision = quoteCurrencyPrecision;
        this.referencePrice = normalizeReferencePrice(referencePrice, pricePrecision);
        this.active = active;
    }

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = OffsetDateTime.now();
    }

    public void updateDetails(
            String name,
            AssetType assetType,
            String quoteCurrency,
            int quantityPrecision,
            int pricePrecision,
            int quoteCurrencyPrecision,
            BigDecimal referencePrice
    ) {
        this.name = normalizeName(name);
        this.assetType = Objects.requireNonNull(assetType, "Asset type must not be null");
        this.quoteCurrency = MoneyUtils.normalizeCurrency(quoteCurrency);
        validatePrecisions(quantityPrecision, pricePrecision, quoteCurrencyPrecision);
        this.quantityPrecision = quantityPrecision;
        this.pricePrecision = pricePrecision;
        this.quoteCurrencyPrecision = quoteCurrencyPrecision;
        this.referencePrice = normalizeReferencePrice(referencePrice, pricePrecision);
    }

    public void changeActiveStatus(boolean active) {
        this.active = active;
    }

    public void requireTradable() {
        if (!this.active) {
            throw new AssetInactiveException();
        }
    }

    public BigDecimal normalizeOrderQuantity(BigDecimal quantity) {
        return validatePositiveScaledDecimal(
                quantity,
                this.quantityPrecision,
                "Order quantity"
        );
    }

    public BigDecimal normalizeOrderPrice(BigDecimal price) {
        return validatePositiveScaledDecimal(
                price,
                this.pricePrecision,
                "Order price"
        );
    }

    public static String normalizeSymbol(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("Asset symbol must not be blank");
        }
        String normalized = symbol.trim().toUpperCase(Locale.ROOT);
        if (!SYMBOL_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Asset symbol contains invalid characters or length");
        }
        return normalized;
    }

    private static String normalizeName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Asset name must not be blank");
        }
        String trimmed = name.trim();
        if (trimmed.length() < 2 || trimmed.length() > 120) {
            throw new IllegalArgumentException("Asset name must be between 2 and 120 characters");
        }
        return trimmed;
    }

    private static void validatePrecisions(
            int quantityPrecision,
            int pricePrecision,
            int quoteCurrencyPrecision
    ) {
        if (quantityPrecision < 0 || quantityPrecision > MAX_ORDER_DECIMAL_PRECISION) {
            throw new IllegalArgumentException(
                    "Quantity precision must be between 0 and " + MAX_ORDER_DECIMAL_PRECISION
            );
        }
        if (pricePrecision < 0 || pricePrecision > MAX_ORDER_DECIMAL_PRECISION) {
            throw new IllegalArgumentException(
                    "Price precision must be between 0 and " + MAX_ORDER_DECIMAL_PRECISION
            );
        }
        if (quoteCurrencyPrecision < 0 || quoteCurrencyPrecision > MAX_CURRENCY_DECIMAL_PRECISION) {
            throw new IllegalArgumentException(
                    "Quote currency precision must be between 0 and " + MAX_CURRENCY_DECIMAL_PRECISION
            );
        }
    }

    private static BigDecimal normalizeReferencePrice(BigDecimal referencePrice, int pricePrecision) {
        if (referencePrice == null) {
            return null;
        }
        BigDecimal validated = validatePositiveScaledDecimal(referencePrice, pricePrecision, "Reference price");
        return validated.setScale(MAX_ORDER_DECIMAL_PRECISION, RoundingMode.UNNECESSARY);
    }

    private static BigDecimal validatePositiveScaledDecimal(
            BigDecimal value,
            int maxScale,
            String label
    ) {
        if (value == null) {
            throw new InvalidAmountException(label + " must not be null");
        }
        BigDecimal stripped = value.stripTrailingZeros();
        if (stripped.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidAmountException(label + " must be greater than zero");
        }
        if (stripped.scale() > maxScale) {
            throw new InvalidAmountException(
                    label + " must not exceed " + maxScale + " decimal places"
            );
        }
        BigDecimal normalized = stripped.setScale(maxScale, RoundingMode.UNNECESSARY);
        int integerDigits = normalized.precision() - normalized.scale();
        if (integerDigits > ORDER_COLUMN_MAX_INTEGER_DIGITS) {
            throw new InvalidAmountException(label + " exceeds maximum supported precision");
        }
        return normalized;
    }

    public UUID getId() {
        return id;
    }

    public String getSymbol() {
        return symbol;
    }

    public String getName() {
        return name;
    }

    public AssetType getAssetType() {
        return assetType;
    }

    public String getQuoteCurrency() {
        return quoteCurrency;
    }

    public int getQuantityPrecision() {
        return quantityPrecision;
    }

    public int getPricePrecision() {
        return pricePrecision;
    }

    public int getQuoteCurrencyPrecision() {
        return quoteCurrencyPrecision;
    }

    public BigDecimal getReferencePrice() {
        return referencePrice == null
                ? null
                : referencePrice.stripTrailingZeros().scale() <= pricePrecision
                        ? referencePrice.setScale(pricePrecision, RoundingMode.UNNECESSARY)
                        : referencePrice;
    }

    public boolean isActive() {
        return active;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Asset other)) return false;
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
