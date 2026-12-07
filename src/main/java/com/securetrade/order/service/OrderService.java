package com.securetrade.order.service;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.service.AssetService;
import com.securetrade.common.exception.DuplicateTransactionException;
import com.securetrade.common.exception.InvalidAmountException;
import com.securetrade.common.exception.OrderNotFoundException;
import com.securetrade.common.exception.UserNotFoundException;
import com.securetrade.common.exception.WalletNotFoundException;
import com.securetrade.common.response.PagedResponse;
import com.securetrade.common.util.IdempotencyUtils;
import com.securetrade.common.util.MoneyUtils;
import com.securetrade.config.TradingProperties;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.holding.repository.AssetHoldingRepository;
import com.securetrade.holding.service.AssetHoldingService;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.order.api.dto.OrderResponse;
import com.securetrade.order.api.dto.OrderStatusHistoryResponse;
import com.securetrade.order.api.dto.PlaceOrderRequest;
import com.securetrade.order.domain.Order;
import com.securetrade.order.domain.OrderSide;
import com.securetrade.order.domain.OrderStatus;
import com.securetrade.order.domain.OrderStatusHistory;
import com.securetrade.order.domain.OrderType;
import com.securetrade.order.repository.OrderRepository;
import com.securetrade.order.repository.OrderStatusHistoryRepository;
import com.securetrade.trade.domain.MatchingJob;
import com.securetrade.trade.repository.MatchingJobRepository;
import com.securetrade.wallet.repository.WalletRepository;
import com.securetrade.wallet.service.WalletService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

@Service
public class OrderService {

    public static final int MAX_PAGE_SIZE = 100;
    private static final BigDecimal BPS_DIVISOR = BigDecimal.valueOf(10_000L);

    public record OrderSubmissionResult(OrderResponse order, boolean idempotentReplay) {
    }

    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository orderStatusHistoryRepository;
    private final MatchingJobRepository matchingJobRepository;
    private final AssetService assetService;
    private final WalletService walletService;
    private final WalletRepository walletRepository;
    private final AssetHoldingService assetHoldingService;
    private final AssetHoldingRepository assetHoldingRepository;
    private final UserRepository userRepository;
    private final TradingProperties tradingProperties;

    public OrderService(
            OrderRepository orderRepository,
            OrderStatusHistoryRepository orderStatusHistoryRepository,
            MatchingJobRepository matchingJobRepository,
            AssetService assetService,
            WalletService walletService,
            WalletRepository walletRepository,
            AssetHoldingService assetHoldingService,
            AssetHoldingRepository assetHoldingRepository,
            UserRepository userRepository,
            TradingProperties tradingProperties
    ) {
        this.orderRepository = orderRepository;
        this.orderStatusHistoryRepository = orderStatusHistoryRepository;
        this.matchingJobRepository = matchingJobRepository;
        this.assetService = assetService;
        this.walletService = walletService;
        this.walletRepository = walletRepository;
        this.assetHoldingService = assetHoldingService;
        this.assetHoldingRepository = assetHoldingRepository;
        this.userRepository = userRepository;
        this.tradingProperties = tradingProperties;
    }

    @Transactional
    public OrderSubmissionResult placeOrder(
            UUID userId,
            PlaceOrderRequest request,
            String rawIdempotencyKey
    ) {
        requireNonNull(userId, "Authenticated user ID is required");
        if (request == null) {
            throw new IllegalArgumentException("Order request must not be null");
        }
        String idempotencyKey = IdempotencyUtils.requireKey(rawIdempotencyKey);

        Asset asset = assetService.getTradableAssetBySymbol(request.assetSymbol());

        asset.normalizeOrderQuantity(request.quantity());
        BigDecimal storageQuantity = AssetHolding.normalizeQuantityForStorage(request.quantity());

        BigDecimal storageLimitPrice = null;
        BigDecimal normalizedMaxQuote = null;

        if (request.orderType() == OrderType.LIMIT) {
            if (request.maxQuoteAmount() != null) {
                throw new IllegalArgumentException("LIMIT orders must not specify maxQuoteAmount");
            }
            if (request.limitPrice() == null) {
                throw new InvalidAmountException("Limit price is required for LIMIT orders");
            }
            asset.normalizeOrderPrice(request.limitPrice());
            storageLimitPrice = request.limitPrice()
                    .stripTrailingZeros()
                    .setScale(Asset.MAX_ORDER_DECIMAL_PRECISION, RoundingMode.UNNECESSARY);
        } else {
            if (request.limitPrice() != null) {
                throw new IllegalArgumentException("MARKET orders must not specify limitPrice");
            }
            if (request.side() == OrderSide.BUY) {
                if (request.maxQuoteAmount() == null) {
                    throw new InvalidAmountException("BUY MARKET orders require maxQuoteAmount for price protection");
                }
                normalizedMaxQuote = validateQuoteAmount(request.maxQuoteAmount(), asset.getQuoteCurrencyPrecision());
            } else {
                if (request.maxQuoteAmount() != null) {
                    throw new IllegalArgumentException("SELL MARKET orders must not specify maxQuoteAmount");
                }
            }
        }

        // Acquire financial row lock FIRST to serialize concurrent duplicate or competing orders for this user
        User user = lockFundingSourceAndLoadUser(userId, asset, request.side());

        var existingOrderOpt = orderRepository.findByUserIdAndIdempotencyKey(userId, idempotencyKey);
        if (existingOrderOpt.isPresent()) {
            return handleIdempotentReplay(
                    existingOrderOpt.get(),
                    asset,
                    request.side(),
                    request.orderType(),
                    storageQuantity,
                    storageLimitPrice,
                    normalizedMaxQuote
            );
        }

        Order order = buildOrderWithReservationBreakdown(
                user,
                asset,
                request.side(),
                request.orderType(),
                storageQuantity,
                storageLimitPrice,
                normalizedMaxQuote,
                idempotencyKey
        );

        Order savedOrder = orderRepository.saveAndFlush(order);
        orderStatusHistoryRepository.saveAndFlush(
                new OrderStatusHistory(savedOrder, null, OrderStatus.PENDING, "Order submitted")
        );

        if (savedOrder.getSide() == OrderSide.BUY) {
            walletService.reserveFunds(
                    userId,
                    asset.getQuoteCurrency(),
                    savedOrder.getTotalReservedQuoteAmount(),
                    "ORDER",
                    savedOrder.getId().toString(),
                    "Reserve quote currency for BUY " + savedOrder.getOrderType() + " " + asset.getSymbol()
            );
        } else {
            assetHoldingService.reserveAsset(
                    userId,
                    asset.getId(),
                    savedOrder.getReservedAssetQuantity(),
                    "ORDER",
                    savedOrder.getId().toString(),
                    "Reserve asset quantity for SELL " + savedOrder.getOrderType() + " " + asset.getSymbol()
            );
        }

        savedOrder.markOpen();
        savedOrder = orderRepository.saveAndFlush(savedOrder);
        orderStatusHistoryRepository.saveAndFlush(
                new OrderStatusHistory(savedOrder, OrderStatus.PENDING, OrderStatus.OPEN, "Reservation confirmed")
        );
        matchingJobRepository.saveAndFlush(new MatchingJob(savedOrder, asset));

        return new OrderSubmissionResult(OrderResponse.from(savedOrder), false);
    }

    @Transactional(readOnly = true)
    public PagedResponse<OrderResponse> listOrders(
            UUID userId,
            OrderStatus status,
            OrderSide side,
            String assetSymbol,
            int page,
            int size
    ) {
        requireNonNull(userId, "Authenticated user ID is required");
        if (page < 0) {
            throw new IllegalArgumentException("Page index must not be negative");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("Page size must be between 1 and " + MAX_PAGE_SIZE);
        }

        String normalizedSymbol = (assetSymbol == null || assetSymbol.isBlank())
                ? null
                : Asset.normalizeSymbol(assetSymbol);

        Page<OrderResponse> orderPage = orderRepository
                .findFilteredUserOrders(userId, status, side, normalizedSymbol, PageRequest.of(page, size))
                .map(OrderResponse::from);

        return PagedResponse.from(orderPage);
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrder(UUID userId, UUID orderId) {
        requireNonNull(userId, "Authenticated user ID is required");
        requireNonNull(orderId, "Order ID is required");

        Order order = orderRepository.findByIdAndUserId(orderId, userId)
                .orElseThrow(OrderNotFoundException::new);
        return OrderResponse.from(order);
    }

    @Transactional(readOnly = true)
    public List<OrderStatusHistoryResponse> getOrderHistory(UUID userId, UUID orderId) {
        requireNonNull(userId, "Authenticated user ID is required");
        requireNonNull(orderId, "Order ID is required");

        Order order = orderRepository.findByIdAndUserId(orderId, userId)
                .orElseThrow(OrderNotFoundException::new);

        return orderStatusHistoryRepository.findByOrderIdOrderByCreatedAtAscIdAsc(order.getId())
                .stream()
                .map(OrderStatusHistoryResponse::from)
                .toList();
    }

    @Transactional
    public OrderResponse cancelOrder(UUID userId, UUID orderId, String reason) {
        requireNonNull(userId, "Authenticated user ID is required");
        requireNonNull(orderId, "Order ID is required");

        // Lock Order row first, then release funding source lock in consistent order
        Order order = orderRepository.findByIdAndUserIdForUpdate(orderId, userId)
                .orElseThrow(OrderNotFoundException::new);

        OrderStatus previousStatus = order.getStatus();
        Order.ReservationRelease release = order.cancel(reason);

        if (release.quoteAmount().compareTo(BigDecimal.ZERO) > 0) {
            walletService.releaseFunds(
                    userId,
                    order.getQuoteCurrency(),
                    release.quoteAmount(),
                    "ORDER_CANCEL",
                    order.getId().toString(),
                    "Release remaining quote reservation for cancelled order"
            );
        }

        if (release.assetQuantity().compareTo(BigDecimal.ZERO) > 0) {
            assetHoldingService.releaseAsset(
                    userId,
                    order.getAsset().getId(),
                    release.assetQuantity(),
                    "ORDER_CANCEL",
                    order.getId().toString(),
                    "Release remaining asset reservation for cancelled order"
            );
        }

        Order savedOrder = orderRepository.saveAndFlush(order);
        orderStatusHistoryRepository.saveAndFlush(
                new OrderStatusHistory(
                        savedOrder,
                        previousStatus,
                        OrderStatus.CANCELLED,
                        savedOrder.getCancellationReason()
                )
        );

        return OrderResponse.from(savedOrder);
    }

    private User lockFundingSourceAndLoadUser(UUID userId, Asset asset, OrderSide side) {
        if (side == OrderSide.BUY) {
            walletRepository.findByUserIdAndCurrencyForUpdate(userId, asset.getQuoteCurrency())
                    .orElseThrow(WalletNotFoundException::new);
        } else {
            var holdingOpt = assetHoldingRepository.findByUserIdAndAssetIdForUpdate(userId, asset.getId());
            if (holdingOpt.isEmpty()) {
                return userRepository.findByIdForUpdate(userId)
                        .orElseThrow(UserNotFoundException::new);
            }
        }
        return userRepository.findById(userId)
                .orElseThrow(UserNotFoundException::new);
    }

    private Order buildOrderWithReservationBreakdown(
            User user,
            Asset asset,
            OrderSide side,
            OrderType orderType,
            BigDecimal storageQuantity,
            BigDecimal storageLimitPrice,
            BigDecimal normalizedMaxQuote,
            String idempotencyKey
    ) {
        int quoteScale = asset.getQuoteCurrencyPrecision();
        int feeBps = tradingProperties.feeBps();

        if (side == OrderSide.BUY && orderType == OrderType.LIMIT) {
            BigDecimal notional = storageQuantity.multiply(storageLimitPrice)
                    .setScale(quoteScale, RoundingMode.CEILING);
            if (notional.compareTo(BigDecimal.ZERO) <= 0) {
                throw new InvalidAmountException("Order notional amount is too small");
            }
            BigDecimal feeReserve = notional.multiply(BigDecimal.valueOf(feeBps))
                    .divide(BPS_DIVISOR, quoteScale, RoundingMode.CEILING);

            BigDecimal reservedQuote = MoneyUtils.normalizePositive(notional);
            BigDecimal reservedFee = MoneyUtils.normalizeNonNegative(feeReserve);

            return Order.createBuyLimit(
                    user,
                    asset,
                    storageQuantity,
                    storageLimitPrice,
                    reservedQuote,
                    reservedFee,
                    idempotencyKey
            );
        }

        if (side == OrderSide.BUY && orderType == OrderType.MARKET) {
            BigDecimal totalCap = normalizedMaxQuote;
            BigDecimal principalCap = totalCap.multiply(BPS_DIVISOR)
                    .divide(BigDecimal.valueOf(10_000L + feeBps), quoteScale, RoundingMode.FLOOR);

            if (principalCap.compareTo(BigDecimal.ZERO) <= 0) {
                throw new InvalidAmountException("Maximum spend cap is too small after fee reservation");
            }

            BigDecimal feeCap = totalCap.subtract(principalCap);
            BigDecimal reservedQuote = MoneyUtils.normalizePositive(principalCap);
            BigDecimal reservedFee = MoneyUtils.normalizeNonNegative(feeCap);

            if (reservedQuote.add(reservedFee).compareTo(totalCap) != 0) {
                throw new IllegalStateException("BUY MARKET reservation split invariant violated");
            }

            return Order.createBuyMarket(
                    user,
                    asset,
                    storageQuantity,
                    totalCap,
                    reservedQuote,
                    reservedFee,
                    idempotencyKey
            );
        }

        return Order.createSell(
                user,
                asset,
                orderType,
                storageQuantity,
                storageLimitPrice,
                idempotencyKey
        );
    }

    private OrderSubmissionResult handleIdempotentReplay(
            Order existing,
            Asset asset,
            OrderSide side,
            OrderType orderType,
            BigDecimal storageQuantity,
            BigDecimal storageLimitPrice,
            BigDecimal normalizedMaxQuote
    ) {
        boolean sameParams = existing.getAsset().getId().equals(asset.getId())
                && existing.getSide() == side
                && existing.getOrderType() == orderType
                && existing.getQuantity().compareTo(storageQuantity) == 0
                && decimalsMatch(existing.getLimitPrice(), storageLimitPrice)
                && decimalsMatch(existing.getMaxQuoteAmount(), normalizedMaxQuote);

        if (!sameParams) {
            throw new DuplicateTransactionException(
                    "Idempotency key has already been used with different order parameters"
            );
        }

        return new OrderSubmissionResult(OrderResponse.from(existing), true);
    }

    private BigDecimal validateQuoteAmount(BigDecimal amount, int quoteCurrencyPrecision) {
        BigDecimal normalized = MoneyUtils.normalizePositive(amount);
        if (normalized.stripTrailingZeros().scale() > quoteCurrencyPrecision) {
            throw new InvalidAmountException(
                    "Maximum quote amount must not exceed " + quoteCurrencyPrecision + " decimal places"
            );
        }
        return normalized;
    }

    private boolean decimalsMatch(BigDecimal left, BigDecimal right) {
        if (left == null && right == null) {
            return true;
        }
        if (left == null || right == null) {
            return false;
        }
        return left.compareTo(right) == 0;
    }

    private void requireNonNull(Object value, String message) {
        if (value == null) {
            throw new IllegalArgumentException(message);
        }
    }
}
