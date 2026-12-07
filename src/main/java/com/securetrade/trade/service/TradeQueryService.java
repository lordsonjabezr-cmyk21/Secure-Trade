package com.securetrade.trade.service;

import com.securetrade.asset.domain.Asset;
import com.securetrade.common.exception.OrderNotFoundException;
import com.securetrade.common.exception.TradeNotFoundException;
import com.securetrade.common.response.PagedResponse;
import com.securetrade.order.repository.OrderRepository;
import com.securetrade.trade.api.dto.OrderExecutionResponse;
import com.securetrade.trade.api.dto.UserTradeResponse;
import com.securetrade.trade.domain.Trade;
import com.securetrade.trade.repository.TradeExecutionRepository;
import com.securetrade.trade.repository.TradeRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class TradeQueryService {

    public static final int MAX_PAGE_SIZE = 100;

    private final OrderRepository orderRepository;
    private final TradeRepository tradeRepository;
    private final TradeExecutionRepository tradeExecutionRepository;

    public TradeQueryService(
            OrderRepository orderRepository,
            TradeRepository tradeRepository,
            TradeExecutionRepository tradeExecutionRepository
    ) {
        this.orderRepository = orderRepository;
        this.tradeRepository = tradeRepository;
        this.tradeExecutionRepository = tradeExecutionRepository;
    }

    @Transactional(readOnly = true)
    public List<OrderExecutionResponse> getOrderExecutions(UUID userId, UUID orderId) {
        requireUserId(userId);
        if (orderId == null) {
            throw new IllegalArgumentException("Order ID is required");
        }
        orderRepository.findByIdAndUserId(orderId, userId)
                .orElseThrow(OrderNotFoundException::new);

        return tradeExecutionRepository.findByOrderIdOrderByExecutedAtAscIdAsc(orderId)
                .stream()
                .map(OrderExecutionResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public PagedResponse<UserTradeResponse> listUserTrades(UUID userId, String assetSymbol, int page, int size) {
        requireUserId(userId);
        if (page < 0) {
            throw new IllegalArgumentException("Page index must not be negative");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("Page size must be between 1 and " + MAX_PAGE_SIZE);
        }

        String normalizedSymbol = (assetSymbol == null || assetSymbol.isBlank())
                ? null
                : Asset.normalizeSymbol(assetSymbol);

        Page<UserTradeResponse> tradePage = tradeRepository
                .findUserTrades(userId, normalizedSymbol, PageRequest.of(page, size))
                .map(trade -> UserTradeResponse.fromTradeForUser(trade, userId));

        return PagedResponse.from(tradePage);
    }

    @Transactional(readOnly = true)
    public UserTradeResponse getUserTrade(UUID userId, UUID tradeId) {
        requireUserId(userId);
        if (tradeId == null) {
            throw new IllegalArgumentException("Trade ID is required");
        }
        Trade trade = tradeRepository.findByIdAndParticipantUserId(tradeId, userId)
                .orElseThrow(TradeNotFoundException::new);
        return UserTradeResponse.fromTradeForUser(trade, userId);
    }

    private void requireUserId(UUID userId) {
        if (userId == null) {
            throw new IllegalArgumentException("Authenticated user ID is required");
        }
    }
}
