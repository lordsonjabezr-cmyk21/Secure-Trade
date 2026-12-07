package com.securetrade.trade.domain;

import com.securetrade.asset.domain.Asset;
import com.securetrade.common.util.MoneyUtils;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.identity.domain.User;
import com.securetrade.order.domain.Order;
import com.securetrade.order.domain.OrderSide;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(
        name = "trade_executions",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_trade_executions_trade_order",
                columnNames = {"trade_id", "order_id"}
        )
)
public class TradeExecution {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "trade_id", nullable = false, updatable = false)
    private Trade trade;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 4, updatable = false)
    private OrderSide side;

    @Column(name = "executed_quantity", nullable = false, precision = 20, scale = 8, updatable = false)
    private BigDecimal executedQuantity;

    @Column(name = "execution_price", nullable = false, precision = 20, scale = 8, updatable = false)
    private BigDecimal executionPrice;

    @Column(name = "quote_amount", nullable = false, precision = 20, scale = 4, updatable = false)
    private BigDecimal quoteAmount;

    @Column(name = "fee_amount", nullable = false, precision = 20, scale = 4, updatable = false)
    private BigDecimal feeAmount;

    @Column(name = "executed_at", nullable = false, updatable = false)
    private OffsetDateTime executedAt;

    protected TradeExecution() {
    }

    public TradeExecution(
            Trade trade,
            Order order,
            OrderSide side,
            BigDecimal executedQuantity,
            BigDecimal executionPrice,
            BigDecimal quoteAmount,
            BigDecimal feeAmount
    ) {
        this.trade = Objects.requireNonNull(trade, "Trade must not be null");
        this.order = Objects.requireNonNull(order, "Order must not be null");
        this.user = Objects.requireNonNull(order.getUser(), "Order user must not be null");
        this.side = Objects.requireNonNull(side, "Side must not be null");
        this.executedQuantity = AssetHolding.normalizeQuantityForStorage(executedQuantity);
        this.executionPrice = Objects.requireNonNull(executionPrice)
                .stripTrailingZeros()
                .setScale(Asset.MAX_ORDER_DECIMAL_PRECISION, RoundingMode.UNNECESSARY);
        this.quoteAmount = MoneyUtils.normalizePositive(quoteAmount);
        this.feeAmount = MoneyUtils.normalizeNonNegative(feeAmount);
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

    public Trade getTrade() {
        return trade;
    }

    public Order getOrder() {
        return order;
    }

    public User getUser() {
        return user;
    }

    public OrderSide getSide() {
        return side;
    }

    public BigDecimal getExecutedQuantity() {
        return executedQuantity;
    }

    public BigDecimal getExecutionPrice() {
        return executionPrice;
    }

    public BigDecimal getQuoteAmount() {
        return quoteAmount;
    }

    public BigDecimal getFeeAmount() {
        return feeAmount;
    }

    public OffsetDateTime getExecutedAt() {
        return executedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TradeExecution other)) return false;
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
