package com.securetrade.asset.api;

import com.securetrade.asset.api.dto.AssetResponse;
import com.securetrade.asset.api.dto.CreateAssetRequest;
import com.securetrade.asset.api.dto.UpdateAssetRequest;
import com.securetrade.asset.api.dto.UpdateAssetStatusRequest;
import com.securetrade.asset.service.AssetService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/assets")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAssetController {

    private final AssetService assetService;

    public AdminAssetController(AssetService assetService) {
        this.assetService = assetService;
    }

    @PostMapping
    public ResponseEntity<AssetResponse> createAsset(
            @Valid @RequestBody CreateAssetRequest request
    ) {
        AssetResponse created = assetService.createAsset(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/{id}")
    public ResponseEntity<AssetResponse> updateAsset(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateAssetRequest request
    ) {
        return ResponseEntity.ok(assetService.updateAsset(id, request));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<AssetResponse> updateAssetStatus(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateAssetStatusRequest request
    ) {
        return ResponseEntity.ok(assetService.updateAssetStatus(id, request));
    }
}
