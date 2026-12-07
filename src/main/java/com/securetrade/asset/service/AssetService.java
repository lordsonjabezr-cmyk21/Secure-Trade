package com.securetrade.asset.service;

import com.securetrade.asset.api.dto.AssetResponse;
import com.securetrade.asset.api.dto.CreateAssetRequest;
import com.securetrade.asset.api.dto.UpdateAssetRequest;
import com.securetrade.asset.api.dto.UpdateAssetStatusRequest;
import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.domain.AssetType;
import com.securetrade.asset.repository.AssetRepository;
import com.securetrade.common.exception.AssetNotFoundException;
import com.securetrade.common.exception.DuplicateAssetException;
import com.securetrade.common.response.PagedResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

@Service
public class AssetService {

    public static final int MAX_PAGE_SIZE = 100;

    private final AssetRepository assetRepository;

    public AssetService(AssetRepository assetRepository) {
        this.assetRepository = assetRepository;
    }

    @Transactional(readOnly = true)
    public PagedResponse<AssetResponse> listAssets(
            Boolean active,
            AssetType assetType,
            int page,
            int size
    ) {
        if (page < 0) {
            throw new IllegalArgumentException("Page index must not be negative");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("Page size must be between 1 and " + MAX_PAGE_SIZE);
        }

        PageRequest pageable = PageRequest.of(page, size);
        Page<Asset> assetPage;

        if (active != null && assetType != null) {
            assetPage = assetRepository.findAllByActiveAndAssetTypeOrderBySymbolAsc(active, assetType, pageable);
        } else if (active != null) {
            assetPage = assetRepository.findAllByActiveOrderBySymbolAsc(active, pageable);
        } else if (assetType != null) {
            assetPage = assetRepository.findAllByAssetTypeOrderBySymbolAsc(assetType, pageable);
        } else {
            assetPage = assetRepository.findAllByOrderBySymbolAsc(pageable);
        }

        return PagedResponse.from(assetPage.map(AssetResponse::from));
    }

    @Transactional(readOnly = true)
    public AssetResponse getAssetBySymbol(String symbol) {
        String normalizedSymbol = Asset.normalizeSymbol(symbol);
        Asset asset = assetRepository.findBySymbolIgnoreCase(normalizedSymbol)
                .orElseThrow(AssetNotFoundException::new);
        return AssetResponse.from(asset);
    }

    @Transactional(readOnly = true)
    public Asset getTradableAssetById(UUID assetId) {
        if (assetId == null) {
            throw new IllegalArgumentException("Asset ID must not be null");
        }
        Asset asset = assetRepository.findById(assetId)
                .orElseThrow(AssetNotFoundException::new);
        asset.requireTradable();
        return asset;
    }

    @Transactional(readOnly = true)
    public Asset getTradableAssetBySymbol(String symbol) {
        String normalizedSymbol = Asset.normalizeSymbol(symbol);
        Asset asset = assetRepository.findBySymbolIgnoreCase(normalizedSymbol)
                .orElseThrow(AssetNotFoundException::new);
        asset.requireTradable();
        return asset;
    }

    @Transactional
    public AssetResponse createAsset(CreateAssetRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Create asset request must not be null");
        }

        String normalizedSymbol = Asset.normalizeSymbol(request.symbol());
        if (assetRepository.existsBySymbolIgnoreCase(normalizedSymbol)) {
            throw new DuplicateAssetException();
        }

        boolean active = request.active() == null || request.active();

        Asset asset = new Asset(
                normalizedSymbol,
                request.name(),
                request.assetType(),
                request.quoteCurrency(),
                request.quantityPrecision(),
                request.pricePrecision(),
                request.quoteCurrencyPrecision(),
                request.referencePrice(),
                active
        );

        try {
            Asset saved = assetRepository.saveAndFlush(asset);
            return AssetResponse.from(saved);
        } catch (DataIntegrityViolationException exception) {
            if (isSymbolUniquenessViolation(exception)) {
                throw new DuplicateAssetException();
            }
            throw exception;
        }
    }

    @Transactional
    public AssetResponse updateAsset(UUID assetId, UpdateAssetRequest request) {
        if (assetId == null || request == null) {
            throw new IllegalArgumentException("Asset ID and update request must not be null");
        }

        Asset asset = assetRepository.findById(assetId)
                .orElseThrow(AssetNotFoundException::new);

        asset.updateDetails(
                request.name(),
                request.assetType(),
                request.quoteCurrency(),
                request.quantityPrecision(),
                request.pricePrecision(),
                request.quoteCurrencyPrecision(),
                request.referencePrice()
        );

        Asset saved = assetRepository.saveAndFlush(asset);
        return AssetResponse.from(saved);
    }

    @Transactional
    public AssetResponse updateAssetStatus(UUID assetId, UpdateAssetStatusRequest request) {
        if (assetId == null || request == null || request.active() == null) {
            throw new IllegalArgumentException("Asset ID and active status must not be null");
        }

        Asset asset = assetRepository.findById(assetId)
                .orElseThrow(AssetNotFoundException::new);

        asset.changeActiveStatus(request.active());
        Asset saved = assetRepository.saveAndFlush(asset);
        return AssetResponse.from(saved);
    }

    private boolean isSymbolUniquenessViolation(DataIntegrityViolationException exception) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof org.hibernate.exception.ConstraintViolationException cve) {
                String constraint = cve.getConstraintName();
                if (constraint != null) {
                    String lower = constraint.toLowerCase(Locale.ROOT);
                    if (lower.contains("uq_assets_symbol_upper") || lower.contains("assets_symbol")) {
                        return true;
                    }
                }
                if ("23505".equals(cve.getSQLState())) {
                    String msg = cve.getMessage();
                    if (msg != null && msg.toLowerCase(Locale.ROOT).contains("symbol")) {
                        return true;
                    }
                }
            }
            if (current instanceof java.sql.SQLException sqlEx && "23505".equals(sqlEx.getSQLState())) {
                String msg = sqlEx.getMessage();
                if (msg != null && msg.toLowerCase(Locale.ROOT).contains("symbol")) {
                    return true;
                }
            }
            String message = current.getMessage();
            if (message != null) {
                String lowerMsg = message.toLowerCase(Locale.ROOT);
                if (lowerMsg.contains("uq_assets_symbol_upper") || lowerMsg.contains("assets_symbol_key")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }
}
