package com.securetrade.wallet.api;

import com.securetrade.common.response.PagedResponse;
import com.securetrade.security.UserPrincipal;
import com.securetrade.wallet.api.dto.DepositRequest;
import com.securetrade.wallet.api.dto.WalletOperationResponse;
import com.securetrade.wallet.api.dto.WalletResponse;
import com.securetrade.wallet.api.dto.WalletTransactionResponse;
import com.securetrade.wallet.api.dto.WithdrawRequest;
import com.securetrade.wallet.service.WalletService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/wallets")
public class WalletController {

    private final WalletService walletService;

    public WalletController(WalletService walletService) {
        this.walletService = walletService;
    }

    @GetMapping
    public ResponseEntity<List<WalletResponse>> listWallets(
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(walletService.getUserWallets(principal.getId()));
    }

    @GetMapping("/{currency}")
    public ResponseEntity<WalletResponse> getWallet(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable String currency
    ) {
        return ResponseEntity.ok(walletService.getWallet(principal.getId(), currency));
    }

    @PostMapping("/{currency}/deposit")
    public ResponseEntity<WalletOperationResponse> deposit(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable String currency,
            @RequestHeader(value = "Idempotency-Key", required = false) String headerIdempotencyKey,
            @Valid @RequestBody DepositRequest request
    ) {
        String idempotencyKey = resolveIdempotencyKey(headerIdempotencyKey, request.idempotencyKey());
        WalletOperationResponse response = walletService.deposit(
                principal.getId(),
                currency,
                request.amount(),
                idempotencyKey,
                request.description()
        );
        return ResponseEntity.ok(response);
    }

    @PostMapping("/{currency}/withdraw")
    public ResponseEntity<WalletOperationResponse> withdraw(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable String currency,
            @RequestHeader(value = "Idempotency-Key", required = false) String headerIdempotencyKey,
            @Valid @RequestBody WithdrawRequest request
    ) {
        String idempotencyKey = resolveIdempotencyKey(headerIdempotencyKey, request.idempotencyKey());
        WalletOperationResponse response = walletService.withdraw(
                principal.getId(),
                currency,
                request.amount(),
                idempotencyKey,
                request.description()
        );
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{currency}/transactions")
    public ResponseEntity<PagedResponse<WalletTransactionResponse>> listTransactions(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable String currency,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(
                walletService.getTransactions(principal.getId(), currency, page, size)
        );
    }

    private String resolveIdempotencyKey(String headerKey, String bodyKey) {
        String normalizedHeader = (headerKey == null || headerKey.isBlank()) ? null : headerKey.trim();
        String normalizedBody = (bodyKey == null || bodyKey.isBlank()) ? null : bodyKey.trim();

        if (normalizedHeader != null && normalizedBody != null && !normalizedHeader.equals(normalizedBody)) {
            throw new IllegalArgumentException("Idempotency key mismatch between header and request body");
        }

        String resolved = normalizedBody != null ? normalizedBody : normalizedHeader;
        if (resolved == null) {
            throw new IllegalArgumentException("Idempotency key is required");
        }
        return resolved;
    }
}
