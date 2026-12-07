package com.securetrade.wallet.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record WithdrawRequest(
        @NotNull(message = "Withdrawal amount is required")
        @DecimalMin(value = "0.0001", message = "Withdrawal amount must be at least 0.0001")
        @Digits(integer = 16, fraction = 4, message = "Withdrawal amount must have at most 16 integer digits and 4 decimal places")
        BigDecimal amount,

        @Size(max = 100, message = "Idempotency key must not exceed 100 characters")
        String idempotencyKey,

        @Size(max = 255, message = "Description must not exceed 255 characters")
        String description
) {
}
