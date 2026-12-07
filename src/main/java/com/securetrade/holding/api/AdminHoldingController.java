package com.securetrade.holding.api;

import com.securetrade.common.util.IdempotencyUtils;
import com.securetrade.holding.api.dto.AdminCreditHoldingRequest;
import com.securetrade.holding.api.dto.AssetHoldingOperationResponse;
import com.securetrade.holding.service.AssetHoldingService;
import com.securetrade.security.UserPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/holdings")
@PreAuthorize("hasRole('ADMIN')")
public class AdminHoldingController {

    private final AssetHoldingService assetHoldingService;

    public AdminHoldingController(AssetHoldingService assetHoldingService) {
        this.assetHoldingService = assetHoldingService;
    }

    @PostMapping("/credit")
    public ResponseEntity<AssetHoldingOperationResponse> creditHolding(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestHeader(value = "Idempotency-Key", required = false) String headerIdempotencyKey,
            @Valid @RequestBody AdminCreditHoldingRequest request
    ) {
        String idempotencyKey = IdempotencyUtils.resolveKey(headerIdempotencyKey, request.idempotencyKey());
        AssetHoldingOperationResponse response = assetHoldingService.adminCreditHolding(
                principal.getId(),
                request.userId(),
                request.assetSymbol(),
                request.quantity(),
                request.reason(),
                idempotencyKey
        );
        return ResponseEntity.ok(response);
    }
}
