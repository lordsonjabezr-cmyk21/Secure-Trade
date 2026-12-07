package com.securetrade.holding.domain;

import com.securetrade.asset.domain.Asset;
import com.securetrade.common.exception.InsufficientFundsException;
import com.securetrade.common.exception.InvalidAmountException;
import com.securetrade.identity.domain.User;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(
        name = "asset_holdings",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_holding_user_asset",
                columnNames = {"user_id", "asset_id"}
        )
)
public class AssetHolding {

    public static final int QUANTITY_SCALE = Asset.MAX_ORDER_DECIMAL_PRECISION;
    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY);

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "asset_id", nullable = false, updatable = false)
    private Asset asset;

    @Column(name = "available_quantity", nullable = false, precision = 20, scale = 8)
    private BigDecimal availableQuantity = ZERO;

    @Column(name = "reserved_quantity", nullable = false, precision = 20, scale = 8)
    private BigDecimal reservedQuantity = ZERO;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected AssetHolding() {
    }

    public AssetHolding(User user, Asset asset) {
        this.user = Objects.requireNonNull(user, "User must not be null");
        this.asset = Objects.requireNonNull(asset, "Asset must not be null");
        this.availableQuantity = ZERO;
        this.reservedQuantity = ZERO;
        verifyInvariants();
    }

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
        verifyInvariants();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = OffsetDateTime.now();
        verifyInvariants();
    }

    public BigDecimal credit(BigDecimal rawQuantity) {
        BigDecimal quantity = normalizeQuantityForStorage(rawQuantity);
        BigDecimal previousTotal = getTotalQuantity();
        this.availableQuantity = this.availableQuantity.add(quantity)
                .setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        verifyInvariants();
        if (getTotalQuantity().subtract(previousTotal).compareTo(quantity) != 0) {
            throw new IllegalStateException("Asset holding credit invariant check failed");
        }
        return quantity;
    }

    public BigDecimal reserve(BigDecimal rawQuantity) {
        BigDecimal quantity = normalizeQuantityForStorage(rawQuantity);
        if (this.availableQuantity.compareTo(quantity) < 0) {
            throw new InsufficientFundsException("Insufficient available asset holdings");
        }
        BigDecimal previousTotal = getTotalQuantity();
        this.availableQuantity = this.availableQuantity.subtract(quantity)
                .setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        this.reservedQuantity = this.reservedQuantity.add(quantity)
                .setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        verifyInvariants();
        if (getTotalQuantity().compareTo(previousTotal) != 0) {
            throw new IllegalStateException("Asset holding reserve invariant check failed");
        }
        return quantity;
    }

    public BigDecimal release(BigDecimal rawQuantity) {
        BigDecimal quantity = normalizeQuantityForStorage(rawQuantity);
        if (this.reservedQuantity.compareTo(quantity) < 0) {
            throw new InsufficientFundsException("Insufficient reserved asset holdings to release");
        }
        BigDecimal previousTotal = getTotalQuantity();
        this.reservedQuantity = this.reservedQuantity.subtract(quantity)
                .setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        this.availableQuantity = this.availableQuantity.add(quantity)
                .setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        verifyInvariants();
        if (getTotalQuantity().compareTo(previousTotal) != 0) {
            throw new IllegalStateException("Asset holding release invariant check failed");
        }
        return quantity;
    }

    public BigDecimal debitReserved(BigDecimal rawQuantity) {
        BigDecimal quantity = normalizeQuantityForStorage(rawQuantity);
        if (this.reservedQuantity.compareTo(quantity) < 0) {
            throw new InsufficientFundsException("Insufficient reserved asset holdings for settlement debit");
        }
        BigDecimal previousTotal = getTotalQuantity();
        this.reservedQuantity = this.reservedQuantity.subtract(quantity)
                .setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        verifyInvariants();
        if (previousTotal.subtract(getTotalQuantity()).compareTo(quantity) != 0) {
            throw new IllegalStateException("Asset holding settlement debit invariant check failed");
        }
        return quantity;
    }

    public BigDecimal getTotalQuantity() {
        return availableQuantity.add(reservedQuantity).setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY);
    }

    public static BigDecimal normalizeQuantityForStorage(BigDecimal rawQuantity) {
        if (rawQuantity == null) {
            throw new InvalidAmountException("Quantity must not be null");
        }
        BigDecimal stripped = rawQuantity.stripTrailingZeros();
        if (stripped.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidAmountException("Quantity must be greater than zero");
        }
        if (stripped.scale() > QUANTITY_SCALE) {
            throw new InvalidAmountException("Quantity must not exceed 8 decimal places");
        }
        BigDecimal scaled = stripped.setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        int integerDigits = scaled.precision() - scaled.scale();
        if (integerDigits > Asset.ORDER_COLUMN_MAX_INTEGER_DIGITS) {
            throw new InvalidAmountException("Quantity exceeds maximum supported precision");
        }
        return scaled;
    }

    public static BigDecimal normalizeNonNegativeForStorage(BigDecimal rawQuantity) {
        if (rawQuantity == null) {
            throw new InvalidAmountException("Quantity must not be null");
        }
        BigDecimal stripped = rawQuantity.stripTrailingZeros();
        if (stripped.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidAmountException("Quantity must not be negative");
        }
        if (stripped.scale() > QUANTITY_SCALE) {
            throw new InvalidAmountException("Quantity must not exceed 8 decimal places");
        }
        BigDecimal scaled = stripped.setScale(QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        int integerDigits = scaled.precision() - scaled.scale();
        if (integerDigits > Asset.ORDER_COLUMN_MAX_INTEGER_DIGITS) {
            throw new InvalidAmountException("Quantity exceeds maximum supported precision");
        }
        return scaled;
    }

    private void verifyInvariants() {
        if (availableQuantity == null || reservedQuantity == null) {
            throw new IllegalStateException("Holding quantities must not be null");
        }
        if (availableQuantity.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalStateException("Available asset quantity cannot be negative");
        }
        if (reservedQuantity.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalStateException("Reserved asset quantity cannot be negative");
        }
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public Asset getAsset() {
        return asset;
    }

    public BigDecimal getAvailableQuantity() {
        return availableQuantity;
    }

    public BigDecimal getReservedQuantity() {
        return reservedQuantity;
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
        if (!(o instanceof AssetHolding other)) return false;
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
