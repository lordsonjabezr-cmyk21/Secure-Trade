package com.securetrade.trade.api;

import com.securetrade.common.response.PagedResponse;
import com.securetrade.security.UserPrincipal;
import com.securetrade.trade.api.dto.UserTradeResponse;
import com.securetrade.trade.service.TradeQueryService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/trades")
public class TradeController {

    private final TradeQueryService tradeQueryService;

    public TradeController(TradeQueryService tradeQueryService) {
        this.tradeQueryService = tradeQueryService;
    }

    @GetMapping
    public ResponseEntity<PagedResponse<UserTradeResponse>> listUserTrades(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestParam(required = false) String assetSymbol,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(
                tradeQueryService.listUserTrades(principal.getId(), assetSymbol, page, size)
        );
    }

    @GetMapping("/{id}")
    public ResponseEntity<UserTradeResponse> getUserTrade(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id
    ) {
        return ResponseEntity.ok(tradeQueryService.getUserTrade(principal.getId(), id));
    }
}
