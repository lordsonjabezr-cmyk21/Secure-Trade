package com.securetrade.order.api;

import com.securetrade.common.response.PagedResponse;
import com.securetrade.order.api.dto.CancelOrderRequest;
import com.securetrade.order.api.dto.OrderResponse;
import com.securetrade.order.api.dto.OrderStatusHistoryResponse;
import com.securetrade.order.api.dto.PlaceOrderRequest;
import com.securetrade.order.domain.OrderSide;
import com.securetrade.order.domain.OrderStatus;
import com.securetrade.order.service.OrderService;
import com.securetrade.security.UserPrincipal;
import com.securetrade.trade.api.dto.OrderExecutionResponse;
import com.securetrade.trade.service.OrderExecutionFacade;
import com.securetrade.trade.service.TradeQueryService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {

    private final OrderService orderService;
    private final OrderExecutionFacade orderExecutionFacade;
    private final TradeQueryService tradeQueryService;

    public OrderController(
            OrderService orderService,
            OrderExecutionFacade orderExecutionFacade,
            TradeQueryService tradeQueryService
    ) {
        this.orderService = orderService;
        this.orderExecutionFacade = orderExecutionFacade;
        this.tradeQueryService = tradeQueryService;
    }

    @PostMapping
    public ResponseEntity<OrderResponse> placeOrder(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody PlaceOrderRequest request
    ) {
        OrderService.OrderSubmissionResult result =
                orderExecutionFacade.placeAndMatchOrder(principal.getId(), request, idempotencyKey);

        HttpStatus status = result.idempotentReplay() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .header("X-Idempotent-Replay", String.valueOf(result.idempotentReplay()))
                .body(result.order());
    }

    @GetMapping
    public ResponseEntity<PagedResponse<OrderResponse>> listOrders(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) OrderSide side,
            @RequestParam(required = false) String assetSymbol,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(
                orderService.listOrders(principal.getId(), status, side, assetSymbol, page, size)
        );
    }

    @GetMapping("/{id}")
    public ResponseEntity<OrderResponse> getOrder(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id
    ) {
        return ResponseEntity.ok(orderService.getOrder(principal.getId(), id));
    }

    @GetMapping("/{id}/history")
    public ResponseEntity<List<OrderStatusHistoryResponse>> getOrderHistory(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id
    ) {
        return ResponseEntity.ok(orderService.getOrderHistory(principal.getId(), id));
    }

    @GetMapping("/{id}/executions")
    public ResponseEntity<List<OrderExecutionResponse>> getOrderExecutions(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id
    ) {
        return ResponseEntity.ok(tradeQueryService.getOrderExecutions(principal.getId(), id));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<OrderResponse> cancelOrder(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) CancelOrderRequest request
    ) {
        String reason = request != null ? request.reason() : null;
        return ResponseEntity.ok(orderService.cancelOrder(principal.getId(), id, reason));
    }
}
