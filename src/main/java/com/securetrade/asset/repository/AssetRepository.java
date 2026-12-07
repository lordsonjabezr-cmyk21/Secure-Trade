package com.securetrade.asset.repository;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.domain.AssetType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface AssetRepository extends JpaRepository<Asset, UUID> {

    Optional<Asset> findBySymbolIgnoreCase(String symbol);

    boolean existsBySymbolIgnoreCase(String symbol);

    Page<Asset> findAllByOrderBySymbolAsc(Pageable pageable);

    Page<Asset> findAllByActiveOrderBySymbolAsc(boolean active, Pageable pageable);

    Page<Asset> findAllByAssetTypeOrderBySymbolAsc(AssetType assetType, Pageable pageable);

    Page<Asset> findAllByActiveAndAssetTypeOrderBySymbolAsc(boolean active, AssetType assetType, Pageable pageable);
}
