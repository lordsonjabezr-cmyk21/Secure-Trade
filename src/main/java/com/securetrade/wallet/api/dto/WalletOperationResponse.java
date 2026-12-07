package com.securetrade.wallet.api.dto;

public record WalletOperationResponse(
        WalletResponse wallet,
        WalletTransactionResponse transaction,
        boolean idempotentReplay
) {
}
