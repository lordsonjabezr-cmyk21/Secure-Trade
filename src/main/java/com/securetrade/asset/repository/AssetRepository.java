package com.securetrade.asset.repository;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.domain.AssetType;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface AssetRepository extends JpaRepository<Asset, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Asset a WHERE a.id = :id")
    Optional<Asset> findByIdForUpdate(@Param("id") UUID id);

    Optional<Asset> findBySymbolIgnoreCase(String symbol);

    boolean existsBySymbolIgnoreCase(String symbol);

    Page<Asset> findAllByOrderBySymbolAsc(Pageable pageable);

    Page<Asset> findAllByActiveOrderBySymbolAsc(boolean active, Pageable pageable);

    Page<Asset> findAllByAssetTypeOrderBySymbolAsc(AssetType assetType, Pageable pageable);

    Page<Asset> findAllByActiveAndAssetTypeOrderBySymbolAsc(boolean active, AssetType assetType, Pageable pageable);
}
