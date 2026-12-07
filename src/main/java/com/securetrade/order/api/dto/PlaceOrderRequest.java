package com.securetrade.order.api.dto;

import com.securetrade.order.domain.OrderSide;
import com.securetrade.order.domain.OrderType;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record PlaceOrderRequest(
        @NotBlank(message = "Asset symbol is required")
        @Size(max = 20, message = "Asset symbol must not exceed 20 characters")
        String assetSymbol,

        @NotNull(message = "Order side is required")
        OrderSide side,

        @NotNull(message = "Order type is required")
        OrderType orderType,

        @NotNull(message = "Order quantity is required")
        @DecimalMin(value = "0.00000001", message = "Order quantity must be greater than zero")
        @Digits(integer = 12, fraction = 8, message = "Order quantity must have at most 12 integer digits and 8 decimal places")
        BigDecimal quantity,

        @DecimalMin(value = "0.00000001", message = "Limit price must be greater than zero")
        @Digits(integer = 12, fraction = 8, message = "Limit price must have at most 12 integer digits and 8 decimal places")
        BigDecimal limitPrice,

        @DecimalMin(value = "0.0001", message = "Maximum quote amount must be positive")
        @Digits(integer = 16, fraction = 4, message = "Maximum quote amount must have at most 16 integer digits and 4 decimal places")
        BigDecimal maxQuoteAmount
) {
}
