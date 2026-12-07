package com.securetrade.wallet.api.dto;

import com.securetrade.wallet.domain.Wallet;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record WalletResponse(
        UUID walletId,
        String currency,
        BigDecimal availableBalance,
        BigDecimal reservedBalance,
        BigDecimal totalBalance,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
    public static WalletResponse from(Wallet wallet) {
        return new WalletResponse(
                wallet.getId(),
                wallet.getCurrency(),
                wallet.getAvailableBalance(),
                wallet.getReservedBalance(),
                wallet.getTotalBalance(),
                wallet.getCreatedAt(),
                wallet.getUpdatedAt()
        );
    }
}
