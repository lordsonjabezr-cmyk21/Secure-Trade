package com.securetrade.holding.api;

import com.securetrade.common.response.PagedResponse;
import com.securetrade.holding.api.dto.AssetHoldingResponse;
import com.securetrade.holding.api.dto.AssetHoldingTransactionResponse;
import com.securetrade.holding.service.AssetHoldingService;
import com.securetrade.security.UserPrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/holdings")
public class HoldingController {

    private final AssetHoldingService assetHoldingService;

    public HoldingController(AssetHoldingService assetHoldingService) {
        this.assetHoldingService = assetHoldingService;
    }

    @GetMapping
    public ResponseEntity<List<AssetHoldingResponse>> listHoldings(
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(assetHoldingService.getUserHoldings(principal.getId()));
    }

    @GetMapping("/{symbol}")
    public ResponseEntity<AssetHoldingResponse> getHolding(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable String symbol
    ) {
        return ResponseEntity.ok(assetHoldingService.getUserHolding(principal.getId(), symbol));
    }

    @GetMapping("/{symbol}/transactions")
    public ResponseEntity<PagedResponse<AssetHoldingTransactionResponse>> listHoldingTransactions(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable String symbol,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(
                assetHoldingService.getTransactions(principal.getId(), symbol, page, size)
        );
    }
}
