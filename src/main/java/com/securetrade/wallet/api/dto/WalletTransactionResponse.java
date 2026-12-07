package com.securetrade.wallet.api.dto;

import com.securetrade.wallet.domain.WalletTransaction;
import com.securetrade.wallet.domain.WalletTransactionType;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record WalletTransactionResponse(
        UUID transactionId,
        UUID walletId,
        String currency,
        WalletTransactionType transactionType,
        BigDecimal amount,
        BigDecimal availableDelta,
        BigDecimal reservedDelta,
        BigDecimal availableBalanceAfter,
        BigDecimal reservedBalanceAfter,
        String referenceType,
        String referenceId,
        String idempotencyKey,
        String description,
        OffsetDateTime createdAt
) {
    public static WalletTransactionResponse from(WalletTransaction transaction, String currency) {
        return new WalletTransactionResponse(
                transaction.getId(),
                transaction.getWallet().getId(),
                currency,
                transaction.getTransactionType(),
                transaction.getAmount(),
                transaction.getAvailableDelta(),
                transaction.getReservedDelta(),
                transaction.getAvailableBalanceAfter(),
                transaction.getReservedBalanceAfter(),
                transaction.getReferenceType(),
                transaction.getReferenceId(),
                transaction.getIdempotencyKey(),
                transaction.getDescription(),
                transaction.getCreatedAt()
        );
    }
}
