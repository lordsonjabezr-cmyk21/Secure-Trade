package com.securetrade.holding.repository;

import com.securetrade.holding.domain.AssetHolding;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssetHoldingRepository extends JpaRepository<AssetHolding, UUID> {

    @Query("""
            SELECT h FROM AssetHolding h
            JOIN FETCH h.asset a
            WHERE h.user.id = :userId
            ORDER BY a.symbol ASC
            """)
    List<AssetHolding> findAllByUserIdOrderByAssetSymbolAsc(@Param("userId") UUID userId);

    @Query("""
            SELECT h FROM AssetHolding h
            JOIN FETCH h.asset a
            WHERE h.user.id = :userId AND h.asset.id = :assetId
            """)
    Optional<AssetHolding> findByUserIdAndAssetId(
            @Param("userId") UUID userId,
            @Param("assetId") UUID assetId
    );

    @Query("""
            SELECT h.id FROM AssetHolding h
            WHERE h.user.id = :userId AND h.asset.id = :assetId
            """)
    Optional<UUID> findIdByUserIdAndAssetId(
            @Param("userId") UUID userId,
            @Param("assetId") UUID assetId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT h FROM AssetHolding h
            WHERE h.user.id = :userId AND h.asset.id = :assetId
            """)
    Optional<AssetHolding> findByUserIdAndAssetIdForUpdate(
            @Param("userId") UUID userId,
            @Param("assetId") UUID assetId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT h FROM AssetHolding h WHERE h.id IN :ids ORDER BY h.id ASC")
    List<AssetHolding> findAllByIdInForUpdateOrderByIdAsc(@Param("ids") List<UUID> ids);
}
