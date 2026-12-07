package com.securetrade.trade.repository;

import com.securetrade.trade.domain.MatchingJob;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MatchingJobRepository extends JpaRepository<MatchingJob, UUID> {

    Optional<MatchingJob> findByOrderId(UUID orderId);

    @Query("SELECT j.asset.id FROM MatchingJob j WHERE j.order.id = :orderId")
    Optional<UUID> findAssetIdByOrderId(@Param("orderId") UUID orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM MatchingJob j WHERE j.order.id = :orderId")
    Optional<MatchingJob> findByOrderIdForUpdate(@Param("orderId") UUID orderId);

    @Query("""
            SELECT j.order.id FROM MatchingJob j
            WHERE (j.status IN (com.securetrade.trade.domain.MatchingJobStatus.PENDING,
                                com.securetrade.trade.domain.MatchingJobStatus.RETRY_WAIT)
                   AND j.nextAttemptAt <= :now)
               OR (j.status = com.securetrade.trade.domain.MatchingJobStatus.PROCESSING
                   AND j.lockedAt < :staleCutoff)
            ORDER BY j.nextAttemptAt ASC, j.createdAt ASC
            """)
    List<UUID> findRecoverableOrderIds(
            @Param("now") OffsetDateTime now,
            @Param("staleCutoff") OffsetDateTime staleCutoff,
            Pageable pageable
    );
}
