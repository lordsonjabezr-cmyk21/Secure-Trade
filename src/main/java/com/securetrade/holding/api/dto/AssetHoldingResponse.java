package com.securetrade.holding.api.dto;

import com.securetrade.asset.domain.Asset;
import com.securetrade.holding.domain.AssetHolding;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record AssetHoldingResponse(
        UUID holdingId,
        UUID assetId,
        String assetSymbol,
        String assetName,
        BigDecimal availableQuantity,
        BigDecimal reservedQuantity,
        BigDecimal totalQuantity,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
    public static AssetHoldingResponse from(AssetHolding holding) {
        Asset asset = holding.getAsset();
        return new AssetHoldingResponse(
                holding.getId(),
                asset.getId(),
                asset.getSymbol(),
                asset.getName(),
                holding.getAvailableQuantity(),
                holding.getReservedQuantity(),
                holding.getTotalQuantity(),
                holding.getCreatedAt(),
                holding.getUpdatedAt()
        );
    }

    public static AssetHoldingResponse emptyFor(Asset asset) {
        return new AssetHoldingResponse(
                null,
                asset.getId(),
                asset.getSymbol(),
                asset.getName(),
                AssetHolding.ZERO,
                AssetHolding.ZERO,
                AssetHolding.ZERO,
                null,
                null
        );
    }
}
