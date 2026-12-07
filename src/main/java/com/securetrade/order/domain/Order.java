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

    public record BuyFillAdjustment(BigDecimal actualBuyerFee, BigDecimal excessQuoteReleased) {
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

    @Column(name = "cumulative_quote_amount", nullable = false, precision = 20, scale = 4)
    private BigDecimal cumulativeQuoteAmount = MoneyUtils.ZERO;

    @Column(name = "cumulative_fee_amount", nullable = false, precision = 20, scale = 4)
    private BigDecimal cumulativeFeeAmount = MoneyUtils.ZERO;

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

    public BuyFillAdjustment applyBuyFill(
            BigDecimal execQty,
            BigDecimal quoteAmount,
            BigDecimal requestedBuyerFee,
            int feeBps,
            int quoteScale
    ) {
        if (this.side != OrderSide.BUY) {
            throw new InvalidOrderStateException("applyBuyFill called on non-BUY order");
        }
        if (!isCancellable()) {
            throw new InvalidOrderStateException("Order cannot be filled in status " + this.status);
        }
        BigDecimal normalizedQty = AssetHolding.normalizeQuantityForStorage(execQty);
        if (normalizedQty.compareTo(getRemainingQuantity()) > 0) {
            throw new InvalidAmountException("Executed quantity exceeds remaining order quantity");
        }
        BigDecimal normalizedQuote = MoneyUtils.normalizePositive(quoteAmount);
        BigDecimal normalizedRequestedFee = MoneyUtils.normalizeNonNegative(requestedBuyerFee);

        BigDecimal newFilled = this.filledQuantity.add(normalizedQty)
                .setScale(AssetHolding.QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        BigDecimal newRemaining = this.quantity.subtract(newFilled)
                .setScale(AssetHolding.QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        BigDecimal totalReservedBefore = getTotalReservedQuoteAmount();

        BigDecimal actualBuyerFee;
        BigDecimal excessRelease;
        BigDecimal newReservedQuote;
        BigDecimal newReservedFee;

        if (this.orderType == OrderType.LIMIT) {
            if (newRemaining.compareTo(BigDecimal.ZERO) == 0) {
                newReservedQuote = MoneyUtils.ZERO;
                newReservedFee = MoneyUtils.ZERO;
            } else {
                newReservedQuote = newRemaining.multiply(this.limitPrice)
                        .setScale(quoteScale, RoundingMode.CEILING);
                newReservedFee = newReservedQuote.multiply(BigDecimal.valueOf(feeBps))
                        .divide(BigDecimal.valueOf(10_000L), quoteScale, RoundingMode.CEILING);
            }

            BigDecimal requiredRemainingTotal = newReservedQuote.add(newReservedFee);
            BigDecimal availableBudgetForFill = totalReservedBefore.subtract(requiredRemainingTotal);
            if (availableBudgetForFill.compareTo(normalizedQuote) < 0) {
                throw new IllegalStateException("BUY LIMIT fill quote exceeds available reservation");
            }

            BigDecimal feeBudgetForFill = availableBudgetForFill.subtract(normalizedQuote);
            actualBuyerFee = normalizedRequestedFee.min(feeBudgetForFill).max(MoneyUtils.ZERO);
            excessRelease = availableBudgetForFill.subtract(normalizedQuote).subtract(actualBuyerFee)
                    .setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        } else {
            if (totalReservedBefore.compareTo(normalizedQuote) < 0) {
                throw new IllegalStateException("BUY MARKET fill exceeds maxQuoteAmount reservation");
            }
            BigDecimal feeBudgetForFill = totalReservedBefore.subtract(normalizedQuote);
            actualBuyerFee = normalizedRequestedFee.min(feeBudgetForFill).max(MoneyUtils.ZERO);
            BigDecimal remainingCapAfterFill = feeBudgetForFill.subtract(actualBuyerFee)
                    .setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);

            if (newRemaining.compareTo(BigDecimal.ZERO) == 0) {
                newReservedQuote = MoneyUtils.ZERO;
                newReservedFee = MoneyUtils.ZERO;
                excessRelease = remainingCapAfterFill;
            } else {
                newReservedQuote = remainingCapAfterFill.multiply(BigDecimal.valueOf(10_000L))
                        .divide(BigDecimal.valueOf(10_000L + feeBps), quoteScale, RoundingMode.FLOOR);
                newReservedFee = remainingCapAfterFill.subtract(newReservedQuote)
                        .setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
                excessRelease = MoneyUtils.ZERO;
            }
        }

        this.filledQuantity = newFilled;
        this.cumulativeQuoteAmount = this.cumulativeQuoteAmount.add(normalizedQuote)
                .setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        this.cumulativeFeeAmount = this.cumulativeFeeAmount.add(actualBuyerFee)
                .setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        this.reservedQuoteAmount = MoneyUtils.normalizeNonNegative(newReservedQuote);
        this.reservedFeeAmount = MoneyUtils.normalizeNonNegative(newReservedFee);
        this.status = (newRemaining.compareTo(BigDecimal.ZERO) == 0)
                ? OrderStatus.FILLED
                : OrderStatus.PARTIALLY_FILLED;

        verifyInvariants();
        return new BuyFillAdjustment(actualBuyerFee, excessRelease);
    }

    public void applySellFill(BigDecimal execQty, BigDecimal quoteAmount, BigDecimal sellerFee) {
        if (this.side != OrderSide.SELL) {
            throw new InvalidOrderStateException("applySellFill called on non-SELL order");
        }
        if (!isCancellable()) {
            throw new InvalidOrderStateException("Order cannot be filled in status " + this.status);
        }
        BigDecimal normalizedQty = AssetHolding.normalizeQuantityForStorage(execQty);
        if (normalizedQty.compareTo(getRemainingQuantity()) > 0) {
            throw new InvalidAmountException("Executed quantity exceeds remaining order quantity");
        }
        if (this.reservedAssetQuantity.compareTo(normalizedQty) < 0) {
            throw new IllegalStateException("SELL fill exceeds reserved asset quantity");
        }

        BigDecimal normalizedQuote = MoneyUtils.normalizePositive(quoteAmount);
        BigDecimal normalizedFee = MoneyUtils.normalizeNonNegative(sellerFee);

        this.filledQuantity = this.filledQuantity.add(normalizedQty)
                .setScale(AssetHolding.QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        this.reservedAssetQuantity = this.reservedAssetQuantity.subtract(normalizedQty)
                .setScale(AssetHolding.QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        this.cumulativeQuoteAmount = this.cumulativeQuoteAmount.add(normalizedQuote)
                .setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        this.cumulativeFeeAmount = this.cumulativeFeeAmount.add(normalizedFee)
                .setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        this.status = (getRemainingQuantity().compareTo(BigDecimal.ZERO) == 0)
                ? OrderStatus.FILLED
                : OrderStatus.PARTIALLY_FILLED;

        verifyInvariants();
    }

    public ReservationRelease cancelMarketRemainder(String reason) {
        if (this.orderType != OrderType.MARKET) {
            throw new InvalidOrderStateException("Only MARKET orders can expire via IOC remainder cancellation");
        }
        return cancel(reason);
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
            if (cumulativeQuoteAmount.add(cumulativeFeeAmount).compareTo(maxQuoteAmount) > 0) {
                throw new IllegalStateException("Cumulative BUY MARKET spend and fees exceed maxQuoteAmount");
            }
        } else if (maxQuoteAmount != null) {
            throw new IllegalStateException("maxQuoteAmount is only valid for BUY MARKET orders");
        }
        if (reservedQuoteAmount.compareTo(BigDecimal.ZERO) < 0
                || reservedFeeAmount.compareTo(BigDecimal.ZERO) < 0
                || reservedAssetQuantity.compareTo(BigDecimal.ZERO) < 0
                || cumulativeQuoteAmount.compareTo(BigDecimal.ZERO) < 0
                || cumulativeFeeAmount.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalStateException("Order reservations and cumulative amounts cannot be negative");
        }
        if (side == OrderSide.SELL && reservedAssetQuantity.compareTo(getRemainingQuantity()) != 0
                && status != OrderStatus.CANCELLED && status != OrderStatus.REJECTED) {
            throw new IllegalStateException("SELL reserved asset quantity must equal remaining quantity");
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

    public BigDecimal getCumulativeQuoteAmount() {
        return cumulativeQuoteAmount;
    }

    public BigDecimal getCumulativeFeeAmount() {
        return cumulativeFeeAmount;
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
