package com.securetrade.asset.api.dto;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.domain.AssetType;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record AssetResponse(
        UUID id,
        String symbol,
        String name,
        AssetType assetType,
        String quoteCurrency,
        int quantityPrecision,
        int pricePrecision,
        int quoteCurrencyPrecision,
        BigDecimal referencePrice,
        boolean active,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
    public static AssetResponse from(Asset asset) {
        return new AssetResponse(
                asset.getId(),
                asset.getSymbol(),
                asset.getName(),
                asset.getAssetType(),
                asset.getQuoteCurrency(),
                asset.getQuantityPrecision(),
                asset.getPricePrecision(),
                asset.getQuoteCurrencyPrecision(),
                asset.getReferencePrice(),
                asset.isActive(),
                asset.getCreatedAt(),
                asset.getUpdatedAt()
        );
    }
}
