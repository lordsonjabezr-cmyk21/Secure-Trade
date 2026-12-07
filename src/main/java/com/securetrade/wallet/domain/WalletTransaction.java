package com.securetrade.wallet.domain;

import com.securetrade.common.util.MoneyUtils;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "wallet_transactions")
public class WalletTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "wallet_id", nullable = false, updatable = false)
    private Wallet wallet;

    @Enumerated(EnumType.STRING)
    @Column(name = "transaction_type", nullable = false, length = 30, updatable = false)
    private WalletTransactionType transactionType;

    @Column(nullable = false, precision = 20, scale = 4, updatable = false)
    private BigDecimal amount;

    @Column(name = "available_delta", nullable = false, precision = 20, scale = 4, updatable = false)
    private BigDecimal availableDelta;

    @Column(name = "reserved_delta", nullable = false, precision = 20, scale = 4, updatable = false)
    private BigDecimal reservedDelta;

    @Column(name = "available_balance_after", nullable = false, precision = 20, scale = 4, updatable = false)
    private BigDecimal availableBalanceAfter;

    @Column(name = "reserved_balance_after", nullable = false, precision = 20, scale = 4, updatable = false)
    private BigDecimal reservedBalanceAfter;

    @Column(name = "reference_type", length = 50, updatable = false)
    private String referenceType;

    @Column(name = "reference_id", length = 100, updatable = false)
    private String referenceId;

    @Column(name = "idempotency_key", length = 100, updatable = false)
    private String idempotencyKey;

    @Column(length = 255, updatable = false)
    private String description;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected WalletTransaction() {
    }

    private WalletTransaction(
            Wallet wallet,
            WalletTransactionType transactionType,
            BigDecimal amount,
            BigDecimal availableDelta,
            BigDecimal reservedDelta,
            BigDecimal availableBalanceAfter,
            BigDecimal reservedBalanceAfter,
            String referenceType,
            String referenceId,
            String idempotencyKey,
            String description
    ) {
        this.wallet = Objects.requireNonNull(wallet, "Wallet must not be null");
        this.transactionType = Objects.requireNonNull(transactionType, "Transaction type must not be null");
        this.amount = MoneyUtils.normalizePositive(amount);
        this.availableDelta = Objects.requireNonNull(availableDelta, "Available delta must not be null")
                .setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        this.reservedDelta = Objects.requireNonNull(reservedDelta, "Reserved delta must not be null")
                .setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        this.availableBalanceAfter = MoneyUtils.normalizeNonNegative(availableBalanceAfter);
        this.reservedBalanceAfter = MoneyUtils.normalizeNonNegative(reservedBalanceAfter);
        this.referenceType = referenceType;
        this.referenceId = referenceId;
        this.idempotencyKey = idempotencyKey;
        this.description = description;
    }

    public static WalletTransaction record(
            Wallet wallet,
            WalletTransactionType transactionType,
            BigDecimal amount,
            BigDecimal availableDelta,
            BigDecimal reservedDelta,
            String referenceType,
            String referenceId,
            String idempotencyKey,
            String description
    ) {
        return new WalletTransaction(
                wallet,
                transactionType,
                amount,
                availableDelta,
                reservedDelta,
                wallet.getAvailableBalance(),
                wallet.getReservedBalance(),
                referenceType,
                referenceId,
                idempotencyKey,
                description
        );
    }

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = OffsetDateTime.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public Wallet getWallet() {
        return wallet;
    }

    public WalletTransactionType getTransactionType() {
        return transactionType;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getAvailableDelta() {
        return availableDelta;
    }

    public BigDecimal getReservedDelta() {
        return reservedDelta;
    }

    public BigDecimal getAvailableBalanceAfter() {
        return availableBalanceAfter;
    }

    public BigDecimal getReservedBalanceAfter() {
        return reservedBalanceAfter;
    }

    public String getReferenceType() {
        return referenceType;
    }

    public String getReferenceId() {
        return referenceId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getDescription() {
        return description;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof WalletTransaction other)) return false;
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
