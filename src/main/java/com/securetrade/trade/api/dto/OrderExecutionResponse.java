package com.securetrade.trade.api.dto;

import com.securetrade.order.domain.OrderSide;
import com.securetrade.trade.domain.TradeExecution;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record OrderExecutionResponse(
        UUID id,
        UUID tradeId,
        UUID orderId,
        String assetSymbol,
        String quoteCurrency,
        OrderSide side,
        BigDecimal executedQuantity,
        BigDecimal executionPrice,
        BigDecimal quoteAmount,
        BigDecimal feeAmount,
        OffsetDateTime executedAt
) {
    public static OrderExecutionResponse from(TradeExecution execution) {
        return new OrderExecutionResponse(
                execution.getId(),
                execution.getTrade().getId(),
                execution.getOrder().getId(),
                execution.getTrade().getAsset().getSymbol(),
                execution.getTrade().getQuoteCurrency(),
                execution.getSide(),
                execution.getExecutedQuantity(),
                execution.getExecutionPrice(),
                execution.getQuoteAmount(),
                execution.getFeeAmount(),
                execution.getExecutedAt()
        );
    }
}
