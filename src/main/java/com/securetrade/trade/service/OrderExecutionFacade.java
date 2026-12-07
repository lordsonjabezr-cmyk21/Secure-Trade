package com.securetrade.trade.service;

import com.securetrade.order.api.dto.OrderResponse;
import com.securetrade.order.api.dto.PlaceOrderRequest;
import com.securetrade.order.service.OrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Coordinates order placement (Transaction 1) and immediate deterministic matching (Transaction 2)
 * without spanning locks across unrelated transactions or rolling back an accepted order reservation
 * if transient matching execution requires outbox recovery.
 */
@Service
public class OrderExecutionFacade {

    private static final Logger log = LoggerFactory.getLogger(OrderExecutionFacade.class);

    private final OrderService orderService;
    private final MatchingEngineService matchingEngineService;

    public OrderExecutionFacade(OrderService orderService, MatchingEngineService matchingEngineService) {
        this.orderService = orderService;
        this.matchingEngineService = matchingEngineService;
    }

    public OrderService.OrderSubmissionResult placeAndMatchOrder(
            UUID userId,
            PlaceOrderRequest request,
            String idempotencyKey
    ) {
        OrderService.OrderSubmissionResult submission = orderService.placeOrder(userId, request, idempotencyKey);
        if (submission.idempotentReplay()) {
            return submission;
        }

        UUID orderId = submission.order().id();
        try {
            matchingEngineService.processMatchingJob(orderId);
        } catch (RuntimeException ex) {
            log.warn("Immediate matching failed for order {}, queued for recovery: {}", orderId, ex.getMessage(), ex);
            matchingEngineService.recordMatchingFailure(orderId, ex);
            return submission;
        }

        OrderResponse updatedOrder = orderService.getOrder(userId, orderId);
        return new OrderService.OrderSubmissionResult(updatedOrder, false);
    }
}
