package com.securetrade.asset.api.dto;

import jakarta.validation.constraints.NotNull;

public record UpdateAssetStatusRequest(
        @NotNull(message = "Active status is required")
        Boolean active
) {
}
