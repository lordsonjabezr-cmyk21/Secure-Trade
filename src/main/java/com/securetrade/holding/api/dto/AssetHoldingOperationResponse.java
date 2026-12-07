package com.securetrade.holding.api.dto;

public record AssetHoldingOperationResponse(
        AssetHoldingResponse holding,
        AssetHoldingTransactionResponse transaction,
        boolean idempotentReplay
) {
}
