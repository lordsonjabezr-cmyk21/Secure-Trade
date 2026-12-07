package com.securetrade.trade.service;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.domain.AssetType;
import com.securetrade.asset.repository.AssetRepository;
import com.securetrade.config.TradingProperties;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.holding.repository.AssetHoldingRepository;
import com.securetrade.holding.service.AssetHoldingService;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.order.domain.Order;
import com.securetrade.order.domain.OrderStatus;
import com.securetrade.order.domain.OrderType;
import com.securetrade.order.repository.OrderRepository;
import com.securetrade.order.repository.OrderStatusHistoryRepository;
import com.securetrade.trade.domain.MatchingJob;
import com.securetrade.trade.domain.MatchingJobStatus;
import com.securetrade.trade.repository.MatchingJobRepository;
import com.securetrade.wallet.domain.Wallet;
import com.securetrade.wallet.repository.WalletRepository;
import com.securetrade.wallet.service.WalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class MatchingEngineServiceTests {

    private static final UUID BUYER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID SELLER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ASSET_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID TAKER_ORDER_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID MAKER_ORDER_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");

    private MatchingJobRepository matchingJobRepository;
    private AssetRepository assetRepository;
    private OrderRepository orderRepository;
    private OrderStatusHistoryRepository historyRepository;
    private WalletRepository walletRepository;
    private AssetHoldingRepository holdingRepository;
    private UserRepository userRepository;
    private WalletService walletService;
    private AssetHoldingService holdingService;
    private TradeSettlementService settlementService;
    private MatchingEngineService matchingEngineService;

    private User buyer;
    private User seller;
    private Asset asset;
    private Wallet buyerWallet;
    private Wallet sellerWallet;
    private AssetHolding buyerHolding;
    private AssetHolding sellerHolding;

    @BeforeEach
    void setUp() {
        matchingJobRepository = mock(MatchingJobRepository.class);
        assetRepository = mock(AssetRepository.class);
        orderRepository = mock(OrderRepository.class);
        historyRepository = mock(OrderStatusHistoryRepository.class);
        walletRepository = mock(WalletRepository.class);
        holdingRepository = mock(AssetHoldingRepository.class);
        userRepository = mock(UserRepository.class);
        walletService = mock(WalletService.class);
        holdingService = mock(AssetHoldingService.class);
        settlementService = mock(TradeSettlementService.class);

        matchingEngineService = new MatchingEngineService(
                matchingJobRepository,
                assetRepository,
                orderRepository,
                historyRepository,
                walletRepository,
                holdingRepository,
                userRepository,
                walletService,
                holdingService,
                settlementService,
                new TradingProperties(10)
        );

        buyer = new User("buyer@example.com", "hash", "Buyer");
        ReflectionTestUtils.setField(buyer, "id", BUYER_ID);

        seller = new User("seller@example.com", "hash", "Seller");
        ReflectionTestUtils.setField(seller, "id", SELLER_ID);

        asset = new Asset("AAPL", "Apple Inc.", AssetType.EQUITY, "USD", 4, 2, 4, new BigDecimal("185.00"), true);
        ReflectionTestUtils.setField(asset, "id", ASSET_ID);

        buyerWallet = new Wallet(buyer, "USD");
        ReflectionTestUtils.setField(buyerWallet, "id", UUID.fromString("77777777-7777-7777-7777-777777777777"));
        sellerWallet = new Wallet(seller, "USD");
        ReflectionTestUtils.setField(sellerWallet, "id", UUID.fromString("88888888-8888-8888-8888-888888888888"));

        buyerHolding = new AssetHolding(buyer, asset);
        ReflectionTestUtils.setField(buyerHolding, "id", UUID.fromString("99999999-9999-9999-9999-999999999999"));
        sellerHolding = new AssetHolding(seller, asset);
        ReflectionTestUtils.setField(sellerHolding, "id", UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"));
    }

    @Test
    @DisplayName("Completed matching job short-circuits cleanly without locking or duplicate matching")
    void skipsAlreadyCompletedJob() {
        Order order = Order.createBuyLimit(
                buyer, asset, new BigDecimal("1.0000"), new BigDecimal("100.00"),
                new BigDecimal("100.0000"), new BigDecimal("0.1000"), "k1"
        );
        MatchingJob completed = new MatchingJob(order, asset);
        completed.markCompleted();

        when(matchingJobRepository.findAssetIdByOrderId(TAKER_ORDER_ID)).thenReturn(Optional.of(ASSET_ID));
        when(assetRepository.findByIdForUpdate(ASSET_ID)).thenReturn(Optional.of(asset));
        when(matchingJobRepository.findByOrderIdForUpdate(TAKER_ORDER_ID)).thenReturn(Optional.of(completed));

        assertFalse(matchingEngineService.processMatchingJob(TAKER_ORDER_ID));
        verifyNoInteractions(orderRepository, settlementService);
    }

    @Test
    @DisplayName("MARKET order on inactive asset cancels immediately and releases funds without matching")
    void cancelsMarketOrderOnInactiveAsset() {
        asset.changeActiveStatus(false);
        Order marketBuy = Order.createBuyMarket(
                buyer, asset, new BigDecimal("1.0000"),
                new BigDecimal("100.0000"), new BigDecimal("99.9001"), new BigDecimal("0.0999"), "mkt-inactive"
        );
        ReflectionTestUtils.setField(marketBuy, "id", TAKER_ORDER_ID);
        marketBuy.markOpen();

        MatchingJob job = new MatchingJob(marketBuy, asset);
        OrderRepository.OrderMatchSnapshot snapshot = new OrderRepository.OrderMatchSnapshot(
                BUYER_ID, marketBuy.getSide(), OrderType.MARKET, null, OrderStatus.OPEN, new BigDecimal("1.00000000")
        );
        when(matchingJobRepository.findAssetIdByOrderId(TAKER_ORDER_ID)).thenReturn(Optional.of(ASSET_ID));
        when(assetRepository.findByIdForUpdate(ASSET_ID)).thenReturn(Optional.of(asset));
        when(matchingJobRepository.findByOrderIdForUpdate(TAKER_ORDER_ID)).thenReturn(Optional.of(job));
        when(matchingJobRepository.saveAndFlush(any(MatchingJob.class))).thenAnswer(inv -> inv.getArgument(0));
        when(orderRepository.findOrderMatchSnapshotById(TAKER_ORDER_ID)).thenReturn(Optional.of(snapshot));
        when(orderRepository.findAllByIdInForUpdateOrderByIdAsc(List.of(TAKER_ORDER_ID)))
                .thenReturn(List.of(marketBuy));
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(walletRepository.findIdByUserIdAndCurrency(BUYER_ID, "USD")).thenReturn(Optional.of(buyerWallet.getId()));
        when(holdingRepository.findIdByUserIdAndAssetId(BUYER_ID, ASSET_ID)).thenReturn(Optional.of(buyerHolding.getId()));
        when(walletRepository.findAllByIdInForUpdateOrderByIdAsc(anyList())).thenReturn(List.of(buyerWallet));
        when(holdingRepository.findAllByIdInForUpdateOrderByIdAsc(anyList())).thenReturn(List.of(buyerHolding));

        boolean processed = matchingEngineService.processMatchingJob(TAKER_ORDER_ID);
        assertTrue(processed);
        assertEquals(OrderStatus.CANCELLED, marketBuy.getStatus());
        assertEquals(MatchingJobStatus.COMPLETED, job.getStatus());
        verify(walletService).releaseExcessReservationForSettlement(
                eq(buyerWallet), eq(new BigDecimal("100.0000")), eq("ORDER_IOC_CANCEL"),
                eq(TAKER_ORDER_ID.toString()), anyString());
        verifyNoInteractions(settlementService);
    }

    @Test
    @DisplayName("Matching failure recording transitions job to RETRY_WAIT and exhausts to FAILED")
    void recordsFailuresWithBackoffAndDeadLetters() {
        Order order = Order.createBuyLimit(
                buyer, asset, new BigDecimal("1.0000"), new BigDecimal("100.00"),
                new BigDecimal("100.0000"), new BigDecimal("0.1000"), "k-fail"
        );
        MatchingJob job = new MatchingJob(order, asset);

        when(matchingJobRepository.findAssetIdByOrderId(TAKER_ORDER_ID)).thenReturn(Optional.of(ASSET_ID));
        when(assetRepository.findByIdForUpdate(ASSET_ID)).thenReturn(Optional.of(asset));
        when(matchingJobRepository.findByOrderIdForUpdate(TAKER_ORDER_ID)).thenReturn(Optional.of(job));
        when(matchingJobRepository.saveAndFlush(any(MatchingJob.class))).thenAnswer(inv -> inv.getArgument(0));

        for (int i = 1; i < MatchingJob.DEFAULT_MAX_ATTEMPTS; i++) {
            matchingEngineService.recordMatchingFailure(TAKER_ORDER_ID, new RuntimeException("Transient lock timeout"));
            assertEquals(MatchingJobStatus.RETRY_WAIT, job.getStatus());
            assertEquals(i, job.getAttemptCount());
        }

        matchingEngineService.recordMatchingFailure(TAKER_ORDER_ID, new RuntimeException("Final failure"));
        assertEquals(MatchingJobStatus.FAILED, job.getStatus());
        assertEquals(MatchingJob.DEFAULT_MAX_ATTEMPTS, job.getAttemptCount());
    }
}
