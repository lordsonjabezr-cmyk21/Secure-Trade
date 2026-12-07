package com.securetrade.asset.service;

import com.securetrade.asset.api.dto.AssetResponse;
import com.securetrade.asset.api.dto.CreateAssetRequest;
import com.securetrade.asset.api.dto.UpdateAssetRequest;
import com.securetrade.asset.api.dto.UpdateAssetStatusRequest;
import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.domain.AssetType;
import com.securetrade.asset.repository.AssetRepository;
import com.securetrade.common.exception.AssetInactiveException;
import com.securetrade.common.exception.AssetNotFoundException;
import com.securetrade.common.exception.DuplicateAssetException;
import com.securetrade.common.response.PagedResponse;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AssetServiceTests {

    private static final UUID ASSET_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

    private AssetRepository assetRepository;
    private AssetService assetService;

    @BeforeEach
    void setUp() {
        assetRepository = mock(AssetRepository.class);
        assetService = new AssetService(assetRepository);
    }

    private Asset sampleAsset(boolean active) {
        Asset asset = new Asset(
                "AAPL",
                "Apple Inc. (Simulated)",
                AssetType.EQUITY,
                "USD",
                4,
                2,
                4,
                new BigDecimal("185.00"),
                active
        );
        ReflectionTestUtils.setField(asset, "id", ASSET_ID);
        return asset;
    }

    @Test
    @DisplayName("listAssets validates pagination and supports active/type filtering")
    void listAssetsSupportsFiltersAndValidatesPagination() {
        Asset asset = sampleAsset(true);
        when(assetRepository.findAllByActiveAndAssetTypeOrderBySymbolAsc(true, AssetType.EQUITY, PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(asset), PageRequest.of(0, 10), 1));

        PagedResponse<AssetResponse> response = assetService.listAssets(true, AssetType.EQUITY, 0, 10);
        assertEquals(1, response.items().size());
        assertEquals("AAPL", response.items().get(0).symbol());

        assertThrows(IllegalArgumentException.class, () -> assetService.listAssets(null, null, -1, 10));
        assertThrows(IllegalArgumentException.class, () -> assetService.listAssets(null, null, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> assetService.listAssets(null, null, 0, 101));
    }

    @Test
    @DisplayName("getAssetBySymbol normalizes input and throws AssetNotFoundException when missing")
    void getAssetBySymbolNormalizesAndHandlesMissing() {
        when(assetRepository.findBySymbolIgnoreCase("AAPL")).thenReturn(Optional.of(sampleAsset(true)));
        when(assetRepository.findBySymbolIgnoreCase("MISSING")).thenReturn(Optional.empty());

        AssetResponse found = assetService.getAssetBySymbol(" aapl ");
        assertEquals("AAPL", found.symbol());
        assertThrows(AssetNotFoundException.class, () -> assetService.getAssetBySymbol("missing"));
    }

    @Test
    @DisplayName("getTradableAsset rejects inactive assets")
    void tradableLookupRejectsInactiveAsset() {
        Asset inactive = sampleAsset(false);
        when(assetRepository.findById(ASSET_ID)).thenReturn(Optional.of(inactive));
        when(assetRepository.findBySymbolIgnoreCase("AAPL")).thenReturn(Optional.of(inactive));

        assertThrows(AssetInactiveException.class, () -> assetService.getTradableAssetById(ASSET_ID));
        assertThrows(AssetInactiveException.class, () -> assetService.getTradableAssetBySymbol("AAPL"));
    }

    @Test
    @DisplayName("createAsset rejects pre-checked and DB constraint duplicate symbols")
    void createAssetHandlesDuplicateSymbols() {
        CreateAssetRequest request = new CreateAssetRequest(
                "nvda",
                "NVIDIA Corp (Simulated)",
                AssetType.EQUITY,
                "USD",
                4,
                2,
                4,
                new BigDecimal("120.00"),
                true
        );

        when(assetRepository.existsBySymbolIgnoreCase("NVDA")).thenReturn(true);
        assertThrows(DuplicateAssetException.class, () -> assetService.createAsset(request));
        verify(assetRepository, never()).saveAndFlush(any());

        when(assetRepository.existsBySymbolIgnoreCase("NVDA")).thenReturn(false);
        SQLException sqlEx = new SQLException("duplicate key value violates unique constraint \"uq_assets_symbol_upper\"", "23505");
        ConstraintViolationException cve = new ConstraintViolationException("duplicate", sqlEx, "uq_assets_symbol_upper");
        when(assetRepository.saveAndFlush(any(Asset.class)))
                .thenThrow(new DataIntegrityViolationException("constraint", cve));

        assertThrows(DuplicateAssetException.class, () -> assetService.createAsset(request));
    }

    @Test
    @DisplayName("updateAsset and updateAssetStatus modify entity and handle missing asset")
    void updateAndStatusChangeWork() {
        Asset asset = sampleAsset(true);
        when(assetRepository.findById(ASSET_ID)).thenReturn(Optional.of(asset));
        when(assetRepository.saveAndFlush(asset)).thenReturn(asset);

        AssetResponse updated = assetService.updateAsset(
                ASSET_ID,
                new UpdateAssetRequest(
                        "Apple Updated",
                        AssetType.EQUITY,
                        "USD",
                        6,
                        4,
                        4,
                        new BigDecimal("190.1250")
                )
        );
        assertEquals("Apple Updated", updated.name());
        assertEquals(6, updated.quantityPrecision());
        assertEquals(4, updated.pricePrecision());

        AssetResponse deactivated = assetService.updateAssetStatus(ASSET_ID, new UpdateAssetStatusRequest(false));
        assertFalse(deactivated.active());

        UUID missingId = UUID.randomUUID();
        when(assetRepository.findById(missingId)).thenReturn(Optional.empty());
        assertThrows(AssetNotFoundException.class, () ->
                assetService.updateAssetStatus(missingId, new UpdateAssetStatusRequest(true)));
    }
}
