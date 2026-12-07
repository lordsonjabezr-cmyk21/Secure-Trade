package com.securetrade.order.domain;

import com.securetrade.asset.domain.Asset;
import com.securetrade.common.exception.InvalidAmountException;
import com.securetrade.common.exception.InvalidOrderStateException;
import com.securetrade.common.util.MoneyUtils;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.identity.domain.User;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(
        name = "orders",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_orders_user_idempotency",
                columnNames = {"user_id", "idempotency_key"}
        )
)
public class Order {

    public record ReservationRelease(BigDecimal quoteAmount, BigDecimal assetQuantity) {
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "asset_id", nullable = false, updatable = false)
    private Asset asset;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 4, updatable = false)
    private OrderSide side;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_type", nullable = false, length = 10, updatable = false)
    private OrderType orderType;

    @Column(nullable = false, precision = 20, scale = 8, updatable = false)
    private BigDecimal quantity;

    @Column(name = "filled_quantity", nullable = false, precision = 20, scale = 8)
    private BigDecimal filledQuantity = AssetHolding.ZERO;

    @Column(name = "limit_price", precision = 20, scale = 8, updatable = false)
    private BigDecimal limitPrice;

    @Column(name = "max_quote_amount", precision = 20, scale = 4, updatable = false)
    private BigDecimal maxQuoteAmount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "quote_currency", nullable = false, length = 3, columnDefinition = "CHAR(3)", updatable = false)
    private String quoteCurrency;

    @Column(name = "reserved_quote_amount", nullable = false, precision = 20, scale = 4)
    private BigDecimal reservedQuoteAmount = MoneyUtils.ZERO;

    @Column(name = "reserved_fee_amount", nullable = false, precision = 20, scale = 4)
    private BigDecimal reservedFeeAmount = MoneyUtils.ZERO;

    @Column(name = "reserved_asset_quantity", nullable = false, precision = 20, scale = 8)
    private BigDecimal reservedAssetQuantity = AssetHolding.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderStatus status = OrderStatus.PENDING;

    @Column(name = "idempotency_key", length = 100, updatable = false)
    private String idempotencyKey;

    @Column(name = "cancelled_at")
    private OffsetDateTime cancelledAt;

    @Column(name = "cancellation_reason", length = 255)
    private String cancellationReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Order() {
    }

    private Order(
            User user,
            Asset asset,
            OrderSide side,
            OrderType orderType,
            BigDecimal quantity,
            BigDecimal limitPrice,
            BigDecimal maxQuoteAmount,
            BigDecimal reservedQuoteAmount,
            BigDecimal reservedFeeAmount,
            BigDecimal reservedAssetQuantity,
            String idempotencyKey
    ) {
        this.user = Objects.requireNonNull(user, "User must not be null");
        this.asset = Objects.requireNonNull(asset, "Asset must not be null");
        this.side = Objects.requireNonNull(side, "Order side must not be null");
        this.orderType = Objects.requireNonNull(orderType, "Order type must not be null");
        this.quantity = AssetHolding.normalizeQuantityForStorage(quantity);
        this.filledQuantity = AssetHolding.ZERO;
        this.limitPrice = limitPrice == null ? null : limitPrice.setScale(Asset.MAX_ORDER_DECIMAL_PRECISION, RoundingMode.UNNECESSARY);
        this.maxQuoteAmount = maxQuoteAmount == null ? null : MoneyUtils.normalizePositive(maxQuoteAmount);
        this.quoteCurrency = asset.getQuoteCurrency();
        this.reservedQuoteAmount = MoneyUtils.normalizeNonNegative(reservedQuoteAmount);
        this.reservedFeeAmount = MoneyUtils.normalizeNonNegative(reservedFeeAmount);
        this.reservedAssetQuantity = AssetHolding.normalizeNonNegativeForStorage(reservedAssetQuantity);
        this.status = OrderStatus.PENDING;
        this.idempotencyKey = idempotencyKey;
        verifyInvariants();
    }

    public static Order createBuyLimit(
            User user,
            Asset asset,
            BigDecimal quantity,
            BigDecimal limitPrice,
            BigDecimal reservedQuoteAmount,
            BigDecimal reservedFeeAmount,
            String idempotencyKey
    ) {
        if (limitPrice == null || limitPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidAmountException("Limit price is required for LIMIT orders");
        }
        return new Order(
                user,
                asset,
                OrderSide.BUY,
                OrderType.LIMIT,
                quantity,
                limitPrice,
                null,
                reservedQuoteAmount,
                reservedFeeAmount,
                AssetHolding.ZERO,
                idempotencyKey
        );
    }

    public static Order createBuyMarket(
            User user,
            Asset asset,
            BigDecimal quantity,
            BigDecimal maxQuoteAmount,
            BigDecimal reservedQuoteAmount,
            BigDecimal reservedFeeAmount,
            String idempotencyKey
    ) {
        if (maxQuoteAmount == null || maxQuoteAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidAmountException("Maximum spend cap (maxQuoteAmount) is required for BUY MARKET orders");
        }
        BigDecimal combined = reservedQuoteAmount.add(reservedFeeAmount);
        if (combined.compareTo(maxQuoteAmount) > 0) {
            throw new IllegalStateException("Combined quote and fee reservation cannot exceed maxQuoteAmount");
        }
        return new Order(
                user,
                asset,
                OrderSide.BUY,
                OrderType.MARKET,
                quantity,
                null,
                maxQuoteAmount,
                reservedQuoteAmount,
                reservedFeeAmount,
                AssetHolding.ZERO,
                idempotencyKey
        );
    }

    public static Order createSell(
            User user,
            Asset asset,
            OrderType orderType,
            BigDecimal quantity,
            BigDecimal limitPrice,
            String idempotencyKey
    ) {
        if (orderType == OrderType.LIMIT && (limitPrice == null || limitPrice.compareTo(BigDecimal.ZERO) <= 0)) {
            throw new InvalidAmountException("Limit price is required for LIMIT orders");
        }
        if (orderType == OrderType.MARKET && limitPrice != null) {
            throw new IllegalArgumentException("MARKET orders must not specify a limit price");
        }
        return new Order(
                user,
                asset,
                OrderSide.SELL,
                orderType,
                quantity,
                limitPrice,
                null,
                MoneyUtils.ZERO,
                MoneyUtils.ZERO,
                quantity,
                idempotencyKey
        );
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

    public void markOpen() {
        if (this.status != OrderStatus.PENDING) {
            throw new InvalidOrderStateException("Only PENDING orders can transition to OPEN");
        }
        this.status = OrderStatus.OPEN;
        verifyInvariants();
    }

    public boolean isCancellable() {
        return this.status == OrderStatus.PENDING
                || this.status == OrderStatus.OPEN
                || this.status == OrderStatus.PARTIALLY_FILLED;
    }

    public ReservationRelease cancel(String reason) {
        if (!isCancellable()) {
            throw new InvalidOrderStateException("Order cannot be cancelled in its current state");
        }

        BigDecimal quoteToRelease = this.reservedQuoteAmount.add(this.reservedFeeAmount)
                .setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        BigDecimal assetToRelease = this.reservedAssetQuantity;

        this.reservedQuoteAmount = MoneyUtils.ZERO;
        this.reservedFeeAmount = MoneyUtils.ZERO;
        this.reservedAssetQuantity = AssetHolding.ZERO;
        this.status = OrderStatus.CANCELLED;
        this.cancelledAt = OffsetDateTime.now();
        this.cancellationReason = (reason == null || reason.isBlank()) ? "Cancelled by user" : reason.trim();

        verifyInvariants();
        return new ReservationRelease(quoteToRelease, assetToRelease);
    }

    public BigDecimal getRemainingQuantity() {
        return this.quantity.subtract(this.filledQuantity)
                .setScale(AssetHolding.QUANTITY_SCALE, RoundingMode.UNNECESSARY);
    }

    public BigDecimal getTotalReservedQuoteAmount() {
        return this.reservedQuoteAmount.add(this.reservedFeeAmount)
                .setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
    }

    private void verifyInvariants() {
        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalStateException("Order quantity must be positive");
        }
        if (filledQuantity == null || filledQuantity.compareTo(BigDecimal.ZERO) < 0
                || filledQuantity.compareTo(quantity) > 0) {
            throw new IllegalStateException("Order filledQuantity invariant violated");
        }
        if (orderType == OrderType.LIMIT && (limitPrice == null || limitPrice.compareTo(BigDecimal.ZERO) <= 0)) {
            throw new IllegalStateException("LIMIT order requires positive limitPrice");
        }
        if (orderType == OrderType.MARKET && limitPrice != null) {
            throw new IllegalStateException("MARKET order must not have limitPrice");
        }
        if (side == OrderSide.BUY && orderType == OrderType.MARKET) {
            if (maxQuoteAmount == null || maxQuoteAmount.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalStateException("BUY MARKET order requires positive maxQuoteAmount");
            }
            if (getTotalReservedQuoteAmount().compareTo(maxQuoteAmount) > 0) {
                throw new IllegalStateException("Combined quote and fee reservation exceeds maxQuoteAmount");
            }
        } else if (maxQuoteAmount != null) {
            throw new IllegalStateException("maxQuoteAmount is only valid for BUY MARKET orders");
        }
        if (reservedQuoteAmount.compareTo(BigDecimal.ZERO) < 0
                || reservedFeeAmount.compareTo(BigDecimal.ZERO) < 0
                || reservedAssetQuantity.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalStateException("Order reservations cannot be negative");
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

    public OrderSide getSide() {
        return side;
    }

    public OrderType getOrderType() {
        return orderType;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getFilledQuantity() {
        return filledQuantity;
    }

    public BigDecimal getLimitPrice() {
        return limitPrice;
    }

    public BigDecimal getMaxQuoteAmount() {
        return maxQuoteAmount;
    }

    public String getQuoteCurrency() {
        return quoteCurrency;
    }

    public BigDecimal getReservedQuoteAmount() {
        return reservedQuoteAmount;
    }

    public BigDecimal getReservedFeeAmount() {
        return reservedFeeAmount;
    }

    public BigDecimal getReservedAssetQuantity() {
        return reservedAssetQuantity;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public OffsetDateTime getCancelledAt() {
        return cancelledAt;
    }

    public String getCancellationReason() {
        return cancellationReason;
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
        if (!(o instanceof Order other)) return false;
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
