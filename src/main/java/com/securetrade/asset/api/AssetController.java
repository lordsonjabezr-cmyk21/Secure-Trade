package com.securetrade.asset.api;

import com.securetrade.asset.api.dto.AssetResponse;
import com.securetrade.asset.domain.AssetType;
import com.securetrade.asset.service.AssetService;
import com.securetrade.common.response.PagedResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/assets")
public class AssetController {

    private final AssetService assetService;

    public AssetController(AssetService assetService) {
        this.assetService = assetService;
    }

    @GetMapping
    public ResponseEntity<PagedResponse<AssetResponse>> listAssets(
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) AssetType assetType,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(assetService.listAssets(active, assetType, page, size));
    }

    @GetMapping("/{symbol}")
    public ResponseEntity<AssetResponse> getAssetBySymbol(
            @PathVariable String symbol
    ) {
        return ResponseEntity.ok(assetService.getAssetBySymbol(symbol));
    }
}
