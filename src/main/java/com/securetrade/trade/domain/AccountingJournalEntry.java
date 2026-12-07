package com.securetrade.trade.domain;

import com.securetrade.holding.domain.AssetHolding;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "accounting_journal_entries")
public class AccountingJournalEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "trade_id", nullable = false, updatable = false)
    private Trade trade;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, length = 40, updatable = false)
    private AccountingAccountType accountType;

    @Column(name = "user_id", updatable = false)
    private UUID userId;

    @Column(name = "instrument_code", nullable = false, length = 20, updatable = false)
    private String instrumentCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_side", nullable = false, length = 6, updatable = false)
    private AccountingEntrySide entrySide;

    @Column(nullable = false, precision = 20, scale = 8, updatable = false)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40, updatable = false)
    private AccountingCategory category;

    @Column(name = "reference_order_id", updatable = false)
    private UUID referenceOrderId;

    @Column(length = 255, updatable = false)
    private String description;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected AccountingJournalEntry() {
    }

    public AccountingJournalEntry(
            Trade trade,
            AccountingAccountType accountType,
            UUID userId,
            String instrumentCode,
            AccountingEntrySide entrySide,
            BigDecimal amount,
            AccountingCategory category,
            UUID referenceOrderId,
            String description
    ) {
        this.trade = Objects.requireNonNull(trade, "Trade must not be null");
        this.accountType = Objects.requireNonNull(accountType, "Account type must not be null");
        this.userId = userId;
        this.instrumentCode = Objects.requireNonNull(instrumentCode, "Instrument code must not be null");
        this.entrySide = Objects.requireNonNull(entrySide, "Entry side must not be null");
        this.amount = AssetHolding.normalizeQuantityForStorage(amount);
        this.category = Objects.requireNonNull(category, "Category must not be null");
        this.referenceOrderId = referenceOrderId;
        this.description = description;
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

    public Trade getTrade() {
        return trade;
    }

    public AccountingAccountType getAccountType() {
        return accountType;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getInstrumentCode() {
        return instrumentCode;
    }

    public AccountingEntrySide getEntrySide() {
        return entrySide;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public AccountingCategory getCategory() {
        return category;
    }

    public UUID getReferenceOrderId() {
        return referenceOrderId;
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
        if (!(o instanceof AccountingJournalEntry other)) return false;
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
