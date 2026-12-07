package com.securetrade.trade.api.dto;

import com.securetrade.order.domain.OrderSide;
import com.securetrade.trade.domain.Trade;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

public record UserTradeResponse(
        UUID tradeId,
        UUID orderId,
        String assetSymbol,
        String quoteCurrency,
        OrderSide side,
        BigDecimal executionPrice,
        BigDecimal executedQuantity,
        BigDecimal quoteAmount,
        BigDecimal feeAmount,
        OffsetDateTime executedAt
) {
    public static UserTradeResponse fromTradeForUser(Trade trade, UUID userId) {
        boolean isBuyer = Objects.equals(trade.getBuyerUser().getId(), userId);
        boolean isSeller = Objects.equals(trade.getSellerUser().getId(), userId);
        if (!isBuyer && !isSeller) {
            throw new IllegalArgumentException("User is not a participant in trade " + trade.getId());
        }

        OrderSide side = isBuyer ? OrderSide.BUY : OrderSide.SELL;
        UUID ownOrderId = isBuyer ? trade.getBuyOrder().getId() : trade.getSellOrder().getId();
        BigDecimal ownFee = isBuyer ? trade.getBuyerFeeAmount() : trade.getSellerFeeAmount();

        return new UserTradeResponse(
                trade.getId(),
                ownOrderId,
                trade.getAsset().getSymbol(),
                trade.getQuoteCurrency(),
                side,
                trade.getExecutionPrice(),
                trade.getExecutedQuantity(),
                trade.getQuoteAmount(),
                ownFee,
                trade.getExecutedAt()
        );
    }
}
