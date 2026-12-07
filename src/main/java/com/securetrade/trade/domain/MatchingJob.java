package com.securetrade.trade.domain;

import com.securetrade.asset.domain.Asset;
import com.securetrade.order.domain.Order;
import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "matching_jobs")
public class MatchingJob {

    public static final int DEFAULT_MAX_ATTEMPTS = 5;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, unique = true, updatable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "asset_id", nullable = false, updatable = false)
    private Asset asset;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MatchingJobStatus status = MatchingJobStatus.PENDING;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount = 0;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = DEFAULT_MAX_ATTEMPTS;

    @Column(name = "next_attempt_at", nullable = false)
    private OffsetDateTime nextAttemptAt;

    @Column(name = "locked_at")
    private OffsetDateTime lockedAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected MatchingJob() {
    }

    public MatchingJob(Order order, Asset asset) {
        this.order = Objects.requireNonNull(order, "Order must not be null");
        this.asset = Objects.requireNonNull(asset, "Asset must not be null");
        this.status = MatchingJobStatus.PENDING;
        this.attemptCount = 0;
        this.maxAttempts = DEFAULT_MAX_ATTEMPTS;
        this.nextAttemptAt = OffsetDateTime.now();
    }

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        if (this.nextAttemptAt == null) {
            this.nextAttemptAt = now;
        }
        this.updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = OffsetDateTime.now();
    }

    public void markProcessing() {
        this.status = MatchingJobStatus.PROCESSING;
        this.attemptCount += 1;
        this.lockedAt = OffsetDateTime.now();
    }

    public void markCompleted() {
        this.status = MatchingJobStatus.COMPLETED;
        this.lockedAt = null;
        this.lastError = null;
    }

    public void recordFailure(String errorMessage, OffsetDateTime nextRetryAt) {
        this.attemptCount += 1;
        this.lockedAt = null;
        String sanitized = (errorMessage == null || errorMessage.isBlank()) ? "Matching error" : errorMessage.trim();
        this.lastError = sanitized.length() > 500 ? sanitized.substring(0, 500) : sanitized;
        if (this.attemptCount >= this.maxAttempts) {
            this.status = MatchingJobStatus.FAILED;
        } else {
            this.status = MatchingJobStatus.RETRY_WAIT;
            this.nextAttemptAt = nextRetryAt != null ? nextRetryAt : OffsetDateTime.now().plusSeconds(1);
        }
    }

    public UUID getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public Asset getAsset() {
        return asset;
    }

    public MatchingJobStatus getStatus() {
        return status;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public OffsetDateTime getNextAttemptAt() {
        return nextAttemptAt;
    }

    public OffsetDateTime getLockedAt() {
        return lockedAt;
    }

    public String getLastError() {
        return lastError;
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
        if (!(o instanceof MatchingJob other)) return false;
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
