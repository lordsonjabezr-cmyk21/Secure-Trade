package com.securetrade.order.api.dto;

import com.securetrade.order.domain.OrderStatus;
import com.securetrade.order.domain.OrderStatusHistory;

import java.time.OffsetDateTime;
import java.util.UUID;

public record OrderStatusHistoryResponse(
        UUID id,
        UUID orderId,
        OrderStatus fromStatus,
        OrderStatus toStatus,
        String reason,
        OffsetDateTime createdAt
) {
    public static OrderStatusHistoryResponse from(OrderStatusHistory history) {
        return new OrderStatusHistoryResponse(
                history.getId(),
                history.getOrder().getId(),
                history.getFromStatus(),
                history.getToStatus(),
                history.getReason(),
                history.getCreatedAt()
        );
    }
}
