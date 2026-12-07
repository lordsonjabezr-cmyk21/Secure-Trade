package com.securetrade.asset.api.dto;

import com.securetrade.asset.domain.AssetType;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record CreateAssetRequest(
        @NotBlank(message = "Asset symbol is required")
        @Size(min = 1, max = 20, message = "Asset symbol must be between 1 and 20 characters")
        @Pattern(regexp = "^[A-Za-z][A-Za-z0-9._-]{0,19}$", message = "Asset symbol must start with a letter and contain only letters, digits, '.', '_', or '-'")
        String symbol,

        @NotBlank(message = "Asset name is required")
        @Size(min = 2, max = 120, message = "Asset name must be between 2 and 120 characters")
        String name,

        @NotNull(message = "Asset type is required")
        AssetType assetType,

        @NotBlank(message = "Quote currency is required")
        @Pattern(regexp = "^[A-Za-z]{3}$", message = "Quote currency must be a 3-letter alphabetic code")
        String quoteCurrency,

        @NotNull(message = "Quantity precision is required")
        @Min(value = 0, message = "Quantity precision must be at least 0")
        @Max(value = 8, message = "Quantity precision must not exceed 8")
        Integer quantityPrecision,

        @NotNull(message = "Price precision is required")
        @Min(value = 0, message = "Price precision must be at least 0")
        @Max(value = 8, message = "Price precision must not exceed 8")
        Integer pricePrecision,

        @NotNull(message = "Quote currency precision is required")
        @Min(value = 0, message = "Quote currency precision must be at least 0")
        @Max(value = 4, message = "Quote currency precision must not exceed 4")
        Integer quoteCurrencyPrecision,

        @DecimalMin(value = "0.00000001", message = "Reference price must be positive")
        @Digits(integer = 12, fraction = 8, message = "Reference price must have at most 12 integer digits and 8 decimal places")
        BigDecimal referencePrice,

        Boolean active
) {
}
