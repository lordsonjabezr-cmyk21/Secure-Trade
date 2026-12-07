package com.securetrade.holding.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "asset_holding_transactions")
public class AssetHoldingTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "holding_id", nullable = false, updatable = false)
    private AssetHolding holding;

    @Enumerated(EnumType.STRING)
    @Column(name = "transaction_type", nullable = false, length = 30, updatable = false)
    private AssetHoldingTransactionType transactionType;

    @Column(nullable = false, precision = 20, scale = 8, updatable = false)
    private BigDecimal quantity;

    @Column(name = "available_delta", nullable = false, precision = 20, scale = 8, updatable = false)
    private BigDecimal availableDelta;

    @Column(name = "reserved_delta", nullable = false, precision = 20, scale = 8, updatable = false)
    private BigDecimal reservedDelta;

    @Column(name = "available_quantity_after", nullable = false, precision = 20, scale = 8, updatable = false)
    private BigDecimal availableQuantityAfter;

    @Column(name = "reserved_quantity_after", nullable = false, precision = 20, scale = 8, updatable = false)
    private BigDecimal reservedQuantityAfter;

    @Column(name = "performed_by_user_id", updatable = false)
    private UUID performedByUserId;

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

    protected AssetHoldingTransaction() {
    }

    private AssetHoldingTransaction(
            AssetHolding holding,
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
            String description
    ) {
        this.holding = Objects.requireNonNull(holding, "Holding must not be null");
        this.transactionType = Objects.requireNonNull(transactionType, "Transaction type must not be null");
        this.quantity = AssetHolding.normalizeQuantityForStorage(quantity);
        this.availableDelta = Objects.requireNonNull(availableDelta, "Available delta must not be null")
                .setScale(AssetHolding.QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        this.reservedDelta = Objects.requireNonNull(reservedDelta, "Reserved delta must not be null")
                .setScale(AssetHolding.QUANTITY_SCALE, RoundingMode.UNNECESSARY);
        this.availableQuantityAfter = AssetHolding.normalizeNonNegativeForStorage(availableQuantityAfter);
        this.reservedQuantityAfter = AssetHolding.normalizeNonNegativeForStorage(reservedQuantityAfter);
        this.performedByUserId = performedByUserId;
        this.referenceType = referenceType;
        this.referenceId = referenceId;
        this.idempotencyKey = idempotencyKey;
        this.description = description;
    }

    public static AssetHoldingTransaction record(
            AssetHolding holding,
            AssetHoldingTransactionType transactionType,
            BigDecimal quantity,
            BigDecimal availableDelta,
            BigDecimal reservedDelta,
            UUID performedByUserId,
            String referenceType,
            String referenceId,
            String idempotencyKey,
            String description
    ) {
        return new AssetHoldingTransaction(
                holding,
                transactionType,
                quantity,
                availableDelta,
                reservedDelta,
                holding.getAvailableQuantity(),
                holding.getReservedQuantity(),
                performedByUserId,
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

    public AssetHolding getHolding() {
        return holding;
    }

    public AssetHoldingTransactionType getTransactionType() {
        return transactionType;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getAvailableDelta() {
        return availableDelta;
    }

    public BigDecimal getReservedDelta() {
        return reservedDelta;
    }

    public BigDecimal getAvailableQuantityAfter() {
        return availableQuantityAfter;
    }

    public BigDecimal getReservedQuantityAfter() {
        return reservedQuantityAfter;
    }

    public UUID getPerformedByUserId() {
        return performedByUserId;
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
        if (!(o instanceof AssetHoldingTransaction other)) return false;
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
