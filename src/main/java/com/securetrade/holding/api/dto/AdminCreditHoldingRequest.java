package com.securetrade.holding.api.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.util.UUID;

public record AdminCreditHoldingRequest(
        @NotNull(message = "Target user ID is required")
        UUID userId,

        @NotBlank(message = "Asset symbol is required")
        @Size(max = 20, message = "Asset symbol must not exceed 20 characters")
        String assetSymbol,

        @NotNull(message = "Quantity is required")
        @DecimalMin(value = "0.00000001", message = "Quantity must be greater than zero")
        @Digits(integer = 12, fraction = 8, message = "Quantity must have at most 12 integer digits and 8 decimal places")
        BigDecimal quantity,

        @NotBlank(message = "Funding reason is required")
        @Size(min = 3, max = 255, message = "Funding reason must be between 3 and 255 characters")
        String reason,

        @Size(max = 100, message = "Idempotency key must not exceed 100 characters")
        String idempotencyKey
) {
}
