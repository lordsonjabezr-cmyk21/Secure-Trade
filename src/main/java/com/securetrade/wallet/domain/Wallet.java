package com.securetrade.wallet.domain;

import com.securetrade.common.exception.InsufficientFundsException;
import com.securetrade.common.util.MoneyUtils;
import com.securetrade.identity.domain.User;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(
        name = "wallets",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_wallet_user_currency",
                columnNames = {"user_id", "currency"}
        )
)
public class Wallet {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3, columnDefinition = "CHAR(3)", updatable = false)
    private String currency;

    @Column(name = "available_balance", nullable = false, precision = 20, scale = 4)
    private BigDecimal availableBalance = MoneyUtils.ZERO;

    @Column(name = "reserved_balance", nullable = false, precision = 20, scale = 4)
    private BigDecimal reservedBalance = MoneyUtils.ZERO;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Wallet() {
    }

    public Wallet(User user, String currency) {
        this.user = Objects.requireNonNull(user, "User must not be null");
        this.currency = MoneyUtils.normalizeCurrency(currency);
        this.availableBalance = MoneyUtils.ZERO;
        this.reservedBalance = MoneyUtils.ZERO;
        verifyInvariants();
    }

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        this.createdAt = now;
        this.updatedAt = now;
        verifyInvariants();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = OffsetDateTime.now();
        verifyInvariants();
    }

    public BigDecimal deposit(BigDecimal rawAmount) {
        BigDecimal amount = MoneyUtils.normalizePositive(rawAmount);
        BigDecimal previousTotal = getTotalBalance();
        this.availableBalance = this.availableBalance.add(amount).setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        verifyInvariants();
        if (getTotalBalance().subtract(previousTotal).compareTo(amount) != 0) {
            throw new IllegalStateException("Wallet deposit invariant check failed");
        }
        return amount;
    }

    public BigDecimal withdraw(BigDecimal rawAmount) {
        BigDecimal amount = MoneyUtils.normalizePositive(rawAmount);
        if (this.availableBalance.compareTo(amount) < 0) {
            throw new InsufficientFundsException("Insufficient available balance for withdrawal");
        }
        BigDecimal previousTotal = getTotalBalance();
        this.availableBalance = this.availableBalance.subtract(amount).setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        verifyInvariants();
        if (previousTotal.subtract(getTotalBalance()).compareTo(amount) != 0) {
            throw new IllegalStateException("Wallet withdrawal invariant check failed");
        }
        return amount;
    }

    public BigDecimal reserve(BigDecimal rawAmount) {
        BigDecimal amount = MoneyUtils.normalizePositive(rawAmount);
        if (this.availableBalance.compareTo(amount) < 0) {
            throw new InsufficientFundsException("Insufficient available balance to reserve funds");
        }
        BigDecimal previousTotal = getTotalBalance();
        this.availableBalance = this.availableBalance.subtract(amount).setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        this.reservedBalance = this.reservedBalance.add(amount).setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        verifyInvariants();
        if (getTotalBalance().compareTo(previousTotal) != 0) {
            throw new IllegalStateException("Wallet reservation invariant check failed");
        }
        return amount;
    }

    public BigDecimal release(BigDecimal rawAmount) {
        BigDecimal amount = MoneyUtils.normalizePositive(rawAmount);
        if (this.reservedBalance.compareTo(amount) < 0) {
            throw new InsufficientFundsException("Insufficient reserved balance to release funds");
        }
        BigDecimal previousTotal = getTotalBalance();
        this.reservedBalance = this.reservedBalance.subtract(amount).setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        this.availableBalance = this.availableBalance.add(amount).setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        verifyInvariants();
        if (getTotalBalance().compareTo(previousTotal) != 0) {
            throw new IllegalStateException("Wallet release invariant check failed");
        }
        return amount;
    }

    public BigDecimal debitReserved(BigDecimal rawAmount) {
        BigDecimal amount = MoneyUtils.normalizePositive(rawAmount);
        if (this.reservedBalance.compareTo(amount) < 0) {
            throw new InsufficientFundsException("Insufficient reserved balance for settlement debit");
        }
        BigDecimal previousTotal = getTotalBalance();
        this.reservedBalance = this.reservedBalance.subtract(amount).setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        verifyInvariants();
        if (previousTotal.subtract(getTotalBalance()).compareTo(amount) != 0) {
            throw new IllegalStateException("Wallet settlement debit invariant check failed");
        }
        return amount;
    }

    public BigDecimal getTotalBalance() {
        return availableBalance.add(reservedBalance).setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
    }

    private void verifyInvariants() {
        if (availableBalance == null || reservedBalance == null) {
            throw new IllegalStateException("Wallet balances must not be null");
        }
        if (availableBalance.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalStateException("Available balance cannot be negative");
        }
        if (reservedBalance.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalStateException("Reserved balance cannot be negative");
        }
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getAvailableBalance() {
        return availableBalance;
    }

    public BigDecimal getReservedBalance() {
        return reservedBalance;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Wallet other)) return false;
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
