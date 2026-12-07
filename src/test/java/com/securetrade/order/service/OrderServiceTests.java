package com.securetrade.order.service;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.domain.AssetType;
import com.securetrade.asset.service.AssetService;
import com.securetrade.common.exception.DuplicateTransactionException;
import com.securetrade.common.exception.InsufficientFundsException;
import com.securetrade.common.exception.InvalidAmountException;
import com.securetrade.common.exception.InvalidOrderStateException;
import com.securetrade.config.TradingProperties;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.holding.repository.AssetHoldingRepository;
import com.securetrade.holding.service.AssetHoldingService;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.repository.UserRepository;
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
import com.securetrade.wallet.domain.Wallet;
import com.securetrade.wallet.repository.WalletRepository;
import com.securetrade.wallet.service.WalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OrderServiceTests {

    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ASSET_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ORDER_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private OrderRepository orderRepository;
    private OrderStatusHistoryRepository historyRepository;
    private MatchingJobRepository matchingJobRepository;
    private AssetService assetService;
    private WalletService walletService;
    private WalletRepository walletRepository;
    private AssetHoldingService holdingService;
    private AssetHoldingRepository holdingRepository;
    private UserRepository userRepository;
    private OrderService orderService;
    private User user;
    private Asset asset;
    private Wallet wallet;

    @BeforeEach
    void setUp() {
        orderRepository = mock(OrderRepository.class);
        historyRepository = mock(OrderStatusHistoryRepository.class);
        matchingJobRepository = mock(MatchingJobRepository.class);
        assetService = mock(AssetService.class);
        walletService = mock(WalletService.class);
        walletRepository = mock(WalletRepository.class);
        holdingService = mock(AssetHoldingService.class);
        holdingRepository = mock(AssetHoldingRepository.class);
        userRepository = mock(UserRepository.class);

        orderService = new OrderService(
                orderRepository,
                historyRepository,
                matchingJobRepository,
                assetService,
                walletService,
                walletRepository,
                holdingService,
                holdingRepository,
                userRepository,
                new TradingProperties(10) // 10 bps = 0.10%
        );

        user = new User("buyer@example.com", "hash", "Buyer");
        ReflectionTestUtils.setField(user, "id", USER_ID);

        asset = new Asset("AAPL", "Apple Inc.", AssetType.EQUITY, "USD", 4, 2, 4, new BigDecimal("185.00"), true);
        ReflectionTestUtils.setField(asset, "id", ASSET_ID);

        wallet = new Wallet(user, "USD");
        wallet.deposit(new BigDecimal("5000.00"));
    }

    @Test
    @DisplayName("BUY LIMIT reserves exact principal + fee without double-counting")
    void buyLimitReservesNotionalPlusFee() {
        when(assetService.getTradableAssetBySymbol("AAPL")).thenReturn(asset);
        when(walletRepository.findByUserIdAndCurrencyForUpdate(USER_ID, "USD")).thenReturn(Optional.of(wallet));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(orderRepository.findByUserIdAndIdempotencyKey(USER_ID, "ord-1")).thenReturn(Optional.empty());
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            if (o.getId() == null) {
                ReflectionTestUtils.setField(o, "id", ORDER_ID);
                ReflectionTestUtils.setField(o, "createdAt", OffsetDateTime.now());
            }
            ReflectionTestUtils.setField(o, "updatedAt", OffsetDateTime.now());
            return o;
        });

        PlaceOrderRequest req = new PlaceOrderRequest(
                "AAPL", OrderSide.BUY, OrderType.LIMIT,
                new BigDecimal("10"), new BigDecimal("100.00"), null
        );

        OrderService.OrderSubmissionResult result = orderService.placeOrder(USER_ID, req, "ord-1");

        assertFalse(result.idempotentReplay());
        assertEquals(OrderStatus.OPEN, result.order().status());
        assertEquals(new BigDecimal("1000.0000"), result.order().reservedQuoteAmount());
        assertEquals(new BigDecimal("1.0000"), result.order().reservedFeeAmount());

        verify(walletService).reserveFunds(
                eq(USER_ID),
                eq("USD"),
                eq(new BigDecimal("1001.0000")),
                eq("ORDER"),
                eq(ORDER_ID.toString()),
                anyString()
        );
        verify(matchingJobRepository).saveAndFlush(any(MatchingJob.class));
        verify(historyRepository, times(2)).saveAndFlush(any(OrderStatusHistory.class));
    }

    @Test
    @DisplayName("BUY MARKET splits maxQuoteAmount into principal + fee so sum equals exact cap")
    void buyMarketInclusiveCapSplit() {
        when(assetService.getTradableAssetBySymbol("AAPL")).thenReturn(asset);
        when(walletRepository.findByUserIdAndCurrencyForUpdate(USER_ID, "USD")).thenReturn(Optional.of(wallet));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(orderRepository.findByUserIdAndIdempotencyKey(USER_ID, "mkt-1")).thenReturn(Optional.empty());
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            if (o.getId() == null) {
                ReflectionTestUtils.setField(o, "id", ORDER_ID);
            }
            return o;
        });

        PlaceOrderRequest req = new PlaceOrderRequest(
                "AAPL", OrderSide.BUY, OrderType.MARKET,
                new BigDecimal("5"), null, new BigDecimal("1000.00")
        );

        OrderService.OrderSubmissionResult result = orderService.placeOrder(USER_ID, req, "mkt-1");

        BigDecimal combined = result.order().reservedQuoteAmount().add(result.order().reservedFeeAmount());
        assertEquals(0, new BigDecimal("1000.0000").compareTo(combined));
        verify(walletService).reserveFunds(
                eq(USER_ID),
                eq("USD"),
                eq(new BigDecimal("1000.0000")),
                eq("ORDER"),
                eq(ORDER_ID.toString()),
                anyString()
        );
    }

    @Test
    @DisplayName("SELL order reserves asset holdings and rejects missing holdings")
    void sellOrderReservesHoldings() {
        AssetHolding holding = new AssetHolding(user, asset);
        holding.credit(new BigDecimal("5"));

        when(assetService.getTradableAssetBySymbol("AAPL")).thenReturn(asset);
        when(holdingRepository.findByUserIdAndAssetIdForUpdate(USER_ID, ASSET_ID)).thenReturn(Optional.of(holding));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(orderRepository.findByUserIdAndIdempotencyKey(USER_ID, "sell-1")).thenReturn(Optional.empty());
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            if (o.getId() == null) {
                ReflectionTestUtils.setField(o, "id", ORDER_ID);
            }
            return o;
        });

        PlaceOrderRequest req = new PlaceOrderRequest(
                "AAPL", OrderSide.SELL, OrderType.LIMIT,
                new BigDecimal("2.5"), new BigDecimal("190.00"), null
        );

        OrderService.OrderSubmissionResult result = orderService.placeOrder(USER_ID, req, "sell-1");

        assertEquals(0, new BigDecimal("2.50000000").compareTo(result.order().reservedAssetQuantity()));
        verify(holdingService).reserveAsset(
                eq(USER_ID),
                eq(ASSET_ID),
                eq(new BigDecimal("2.50000000")),
                eq("ORDER"),
                eq(ORDER_ID.toString()),
                anyString()
        );
    }

    @Test
    @DisplayName("Idempotency replays identical order and rejects parameter mismatch with 409 conflict")
    void idempotencyReplayAndConflict() {
        Order existing = Order.createBuyLimit(
                user, asset, new BigDecimal("10.0000"), new BigDecimal("100.00"),
                new BigDecimal("1000.0000"), new BigDecimal("1.0000"), "k1"
        );
        ReflectionTestUtils.setField(existing, "id", ORDER_ID);
        existing.markOpen();

        when(assetService.getTradableAssetBySymbol("AAPL")).thenReturn(asset);
        when(walletRepository.findByUserIdAndCurrencyForUpdate(USER_ID, "USD")).thenReturn(Optional.of(wallet));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(orderRepository.findByUserIdAndIdempotencyKey(USER_ID, "k1")).thenReturn(Optional.of(existing));

        PlaceOrderRequest matchingReq = new PlaceOrderRequest(
                "AAPL", OrderSide.BUY, OrderType.LIMIT,
                new BigDecimal("10"), new BigDecimal("100.00"), null
        );
        OrderService.OrderSubmissionResult replay = orderService.placeOrder(USER_ID, matchingReq, "k1");
        assertTrue(replay.idempotentReplay());
        assertEquals(ORDER_ID, replay.order().id());
        verify(walletService, never()).reserveFunds(any(), any(), any(), any(), any(), any());
        verify(matchingJobRepository, never()).saveAndFlush(any());

        PlaceOrderRequest mismatchedReq = new PlaceOrderRequest(
                "AAPL", OrderSide.BUY, OrderType.LIMIT,
                new BigDecimal("11"), new BigDecimal("100.00"), null
        );
        assertThrows(DuplicateTransactionException.class, () -> orderService.placeOrder(USER_ID, mismatchedReq, "k1"));
    }

    @Test
    @DisplayName("Invalid order type/price combinations and missing idempotency key are rejected")
    void invalidOrderParametersRejected() {
        when(assetService.getTradableAssetBySymbol("AAPL")).thenReturn(asset);

        assertThrows(IllegalArgumentException.class, () ->
                orderService.placeOrder(USER_ID, new PlaceOrderRequest(
                        "AAPL", OrderSide.BUY, OrderType.LIMIT, BigDecimal.ONE, BigDecimal.TEN, null), " "));

        assertThrows(InvalidAmountException.class, () ->
                orderService.placeOrder(USER_ID, new PlaceOrderRequest(
                        "AAPL", OrderSide.BUY, OrderType.LIMIT, BigDecimal.ONE, null, null), "k1"));

        assertThrows(IllegalArgumentException.class, () ->
                orderService.placeOrder(USER_ID, new PlaceOrderRequest(
                        "AAPL", OrderSide.BUY, OrderType.MARKET, BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN), "k2"));

        assertThrows(InvalidAmountException.class, () ->
                orderService.placeOrder(USER_ID, new PlaceOrderRequest(
                        "AAPL", OrderSide.BUY, OrderType.MARKET, BigDecimal.ONE, null, null), "k3"));

        assertThrows(IllegalArgumentException.class, () ->
                orderService.placeOrder(USER_ID, new PlaceOrderRequest(
                        "AAPL", OrderSide.SELL, OrderType.MARKET, BigDecimal.ONE, null, BigDecimal.TEN), "k4"));
    }

    @Test
    @DisplayName("cancelOrder releases remaining reservation once and rejects repeated cancel")
    void cancelOrderReleasesOnce() {
        Order order = Order.createBuyLimit(
                user, asset, new BigDecimal("2.0000"), new BigDecimal("100.00"),
                new BigDecimal("200.0000"), new BigDecimal("0.2000"), "k1"
        );
        ReflectionTestUtils.setField(order, "id", ORDER_ID);
        order.markOpen();

        when(orderRepository.findByIdAndUserIdForUpdate(ORDER_ID, USER_ID)).thenReturn(Optional.of(order));
        when(orderRepository.saveAndFlush(order)).thenReturn(order);

        var cancelled = orderService.cancelOrder(USER_ID, ORDER_ID, "User requested");
        assertEquals(OrderStatus.CANCELLED, cancelled.status());
        verify(walletService).releaseFunds(
                eq(USER_ID), eq("USD"), eq(new BigDecimal("200.2000")),
                eq("ORDER_CANCEL"), eq(ORDER_ID.toString()), anyString()
        );

        assertThrows(InvalidOrderStateException.class, () -> orderService.cancelOrder(USER_ID, ORDER_ID, "Again"));
    }

    @Test
    @DisplayName("SELL order without holding row fails with InsufficientFundsException")
    void sellOrderWithoutHoldingFails() {
        when(assetService.getTradableAssetBySymbol("AAPL")).thenReturn(asset);
        when(holdingRepository.findByUserIdAndAssetIdForUpdate(USER_ID, ASSET_ID)).thenReturn(Optional.empty());
        when(userRepository.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user));
        when(orderRepository.findByUserIdAndIdempotencyKey(USER_ID, "s1")).thenReturn(Optional.empty());
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            ReflectionTestUtils.setField(o, "id", ORDER_ID);
            return o;
        });
        when(holdingService.reserveAsset(eq(USER_ID), eq(ASSET_ID), any(), any(), any(), any()))
                .thenThrow(new InsufficientFundsException("Insufficient available asset holdings"));

        PlaceOrderRequest req = new PlaceOrderRequest(
                "AAPL", OrderSide.SELL, OrderType.MARKET, BigDecimal.ONE, null, null
        );
        assertThrows(InsufficientFundsException.class, () -> orderService.placeOrder(USER_ID, req, "s1"));
    }
}
