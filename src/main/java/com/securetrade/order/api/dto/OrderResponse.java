package com.securetrade.order.api.dto;

import com.securetrade.order.domain.Order;
import com.securetrade.order.domain.OrderSide;
import com.securetrade.order.domain.OrderStatus;
import com.securetrade.order.domain.OrderType;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record OrderResponse(
        UUID id,
        UUID assetId,
        String assetSymbol,
        OrderSide side,
        OrderType orderType,
        OrderStatus status,
        BigDecimal quantity,
        BigDecimal filledQuantity,
        BigDecimal remainingQuantity,
        BigDecimal limitPrice,
        BigDecimal maxQuoteAmount,
        String quoteCurrency,
        BigDecimal reservedQuoteAmount,
        BigDecimal reservedFeeAmount,
        BigDecimal reservedAssetQuantity,
        BigDecimal cumulativeQuoteAmount,
        BigDecimal cumulativeFeeAmount,
        String idempotencyKey,
        OffsetDateTime cancelledAt,
        String cancellationReason,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
    public static OrderResponse from(Order order) {
        return new OrderResponse(
                order.getId(),
                order.getAsset().getId(),
                order.getAsset().getSymbol(),
                order.getSide(),
                order.getOrderType(),
                order.getStatus(),
                order.getQuantity(),
                order.getFilledQuantity(),
                order.getRemainingQuantity(),
                order.getLimitPrice(),
                order.getMaxQuoteAmount(),
                order.getQuoteCurrency(),
                order.getReservedQuoteAmount(),
                order.getReservedFeeAmount(),
                order.getReservedAssetQuantity(),
                order.getCumulativeQuoteAmount(),
                order.getCumulativeFeeAmount(),
                order.getIdempotencyKey(),
                order.getCancelledAt(),
                order.getCancellationReason(),
                order.getCreatedAt(),
                order.getUpdatedAt()
        );
    }
}
