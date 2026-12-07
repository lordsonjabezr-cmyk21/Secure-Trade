package com.securetrade.trade.domain;

import com.securetrade.asset.domain.Asset;
import com.securetrade.common.util.MoneyUtils;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.identity.domain.User;
import com.securetrade.order.domain.Order;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "trades")
public class Trade {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "asset_id", nullable = false, updatable = false)
    private Asset asset;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "buy_order_id", nullable = false, updatable = false)
    private Order buyOrder;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sell_order_id", nullable = false, updatable = false)
    private Order sellOrder;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "buyer_user_id", nullable = false, updatable = false)
    private User buyerUser;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "seller_user_id", nullable = false, updatable = false)
    private User sellerUser;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "taker_order_id", nullable = false, updatable = false)
    private Order takerOrder;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "maker_order_id", nullable = false, updatable = false)
    private Order makerOrder;

    @Column(name = "execution_price", nullable = false, precision = 20, scale = 8, updatable = false)
    private BigDecimal executionPrice;

    @Column(name = "executed_quantity", nullable = false, precision = 20, scale = 8, updatable = false)
    private BigDecimal executedQuantity;

    @Column(name = "quote_amount", nullable = false, precision = 20, scale = 4, updatable = false)
    private BigDecimal quoteAmount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "quote_currency", nullable = false, length = 3, columnDefinition = "CHAR(3)", updatable = false)
    private String quoteCurrency;

    @Column(name = "buyer_fee_amount", nullable = false, precision = 20, scale = 4, updatable = false)
    private BigDecimal buyerFeeAmount;

    @Column(name = "seller_fee_amount", nullable = false, precision = 20, scale = 4, updatable = false)
    private BigDecimal sellerFeeAmount;

    @Column(name = "executed_at", nullable = false, updatable = false)
    private OffsetDateTime executedAt;

    protected Trade() {
    }

    public Trade(
            Asset asset,
            Order buyOrder,
            Order sellOrder,
            Order takerOrder,
            Order makerOrder,
            BigDecimal executionPrice,
            BigDecimal executedQuantity,
            BigDecimal quoteAmount,
            BigDecimal buyerFeeAmount,
            BigDecimal sellerFeeAmount
    ) {
        this.asset = Objects.requireNonNull(asset, "Asset must not be null");
        this.buyOrder = Objects.requireNonNull(buyOrder, "Buy order must not be null");
        this.sellOrder = Objects.requireNonNull(sellOrder, "Sell order must not be null");
        this.buyerUser = Objects.requireNonNull(buyOrder.getUser(), "Buyer user must not be null");
        this.sellerUser = Objects.requireNonNull(sellOrder.getUser(), "Seller user must not be null");
        this.takerOrder = Objects.requireNonNull(takerOrder, "Taker order must not be null");
        this.makerOrder = Objects.requireNonNull(makerOrder, "Maker order must not be null");
        if (Objects.equals(this.buyerUser.getId(), this.sellerUser.getId())) {
            throw new IllegalStateException("Self-trading is prohibited");
        }
        this.executionPrice = Objects.requireNonNull(executionPrice)
                .stripTrailingZeros()
                .setScale(Asset.MAX_ORDER_DECIMAL_PRECISION, RoundingMode.UNNECESSARY);
        this.executedQuantity = AssetHolding.normalizeQuantityForStorage(executedQuantity);
        this.quoteAmount = MoneyUtils.normalizePositive(quoteAmount);
        this.quoteCurrency = asset.getQuoteCurrency();
        this.buyerFeeAmount = MoneyUtils.normalizeNonNegative(buyerFeeAmount);
        this.sellerFeeAmount = MoneyUtils.normalizeNonNegative(sellerFeeAmount);
    }

    @PrePersist
    protected void onCreate() {
        if (this.executedAt == null) {
            this.executedAt = OffsetDateTime.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public Asset getAsset() {
        return asset;
    }

    public Order getBuyOrder() {
        return buyOrder;
    }

    public Order getSellOrder() {
        return sellOrder;
    }

    public User getBuyerUser() {
        return buyerUser;
    }

    public User getSellerUser() {
        return sellerUser;
    }

    public Order getTakerOrder() {
        return takerOrder;
    }

    public Order getMakerOrder() {
        return makerOrder;
    }

    public BigDecimal getExecutionPrice() {
        return executionPrice;
    }

    public BigDecimal getExecutedQuantity() {
        return executedQuantity;
    }

    public BigDecimal getQuoteAmount() {
        return quoteAmount;
    }

    public String getQuoteCurrency() {
        return quoteCurrency;
    }

    public BigDecimal getBuyerFeeAmount() {
        return buyerFeeAmount;
    }

    public BigDecimal getSellerFeeAmount() {
        return sellerFeeAmount;
    }

    public OffsetDateTime getExecutedAt() {
        return executedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Trade other)) return false;
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
