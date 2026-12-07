package com.securetrade.holding.api.dto;

import com.securetrade.holding.domain.AssetHoldingTransaction;
import com.securetrade.holding.domain.AssetHoldingTransactionType;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record AssetHoldingTransactionResponse(
        UUID transactionId,
        UUID holdingId,
        String assetSymbol,
        AssetHoldingTransactionType transactionType,
        BigDecimal quantity,
        BigDecimal availableDelta,
        BigDecimal reservedDelta,
        BigDecimal availableQuantityAfter,
        BigDecimal reservedQuantityAfter,
        UUID performedByUserId,
        String referenceType,
        String referenceId,
        String idempotencyKey,
        String description,
        OffsetDateTime createdAt
) {
    public static AssetHoldingTransactionResponse from(AssetHoldingTransaction tx, String assetSymbol) {
        return new AssetHoldingTransactionResponse(
                tx.getId(),
                tx.getHolding().getId(),
                assetSymbol,
                tx.getTransactionType(),
                tx.getQuantity(),
                tx.getAvailableDelta(),
                tx.getReservedDelta(),
                tx.getAvailableQuantityAfter(),
                tx.getReservedQuantityAfter(),
                tx.getPerformedByUserId(),
                tx.getReferenceType(),
                tx.getReferenceId(),
                tx.getIdempotencyKey(),
                tx.getDescription(),
                tx.getCreatedAt()
        );
    }
}
