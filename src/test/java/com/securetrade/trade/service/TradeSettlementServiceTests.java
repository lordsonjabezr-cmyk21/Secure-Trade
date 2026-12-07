package com.securetrade.trade.service;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.domain.AssetType;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.holding.service.AssetHoldingService;
import com.securetrade.identity.domain.User;
import com.securetrade.order.domain.Order;
import com.securetrade.order.domain.OrderSide;
import com.securetrade.order.domain.OrderStatus;
import com.securetrade.order.domain.OrderStatusHistory;
import com.securetrade.order.domain.OrderType;
import com.securetrade.order.repository.OrderRepository;
import com.securetrade.order.repository.OrderStatusHistoryRepository;
import com.securetrade.trade.domain.AccountingAccountType;
import com.securetrade.trade.domain.AccountingCategory;
import com.securetrade.trade.domain.AccountingEntrySide;
import com.securetrade.trade.domain.AccountingJournalEntry;
import com.securetrade.trade.domain.Trade;
import com.securetrade.trade.domain.TradeExecution;
import com.securetrade.trade.repository.AccountingJournalEntryRepository;
import com.securetrade.trade.repository.TradeExecutionRepository;
import com.securetrade.trade.repository.TradeRepository;
import com.securetrade.wallet.domain.Wallet;
import com.securetrade.wallet.service.WalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class TradeSettlementServiceTests {

    private static final UUID BUYER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID SELLER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ASSET_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID BUY_ORDER_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID SELL_ORDER_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID TRADE_ID = UUID.fromString("66666666-6666-6666-6666-666666666666");

    private TradeRepository tradeRepository;
    private TradeExecutionRepository tradeExecutionRepository;
    private AccountingJournalEntryRepository journalEntryRepository;
    private OrderRepository orderRepository;
    private OrderStatusHistoryRepository historyRepository;
    private WalletService walletService;
    private AssetHoldingService holdingService;
    private TradeSettlementService settlementService;

    private User buyer;
    private User seller;
    private Asset asset;
    private Wallet buyerWallet;
    private Wallet sellerWallet;
    private AssetHolding buyerHolding;
    private AssetHolding sellerHolding;

    @BeforeEach
    void setUp() {
        tradeRepository = mock(TradeRepository.class);
        tradeExecutionRepository = mock(TradeExecutionRepository.class);
        journalEntryRepository = mock(AccountingJournalEntryRepository.class);
        orderRepository = mock(OrderRepository.class);
        historyRepository = mock(OrderStatusHistoryRepository.class);
        walletService = mock(WalletService.class);
        holdingService = mock(AssetHoldingService.class);

        settlementService = new TradeSettlementService(
                tradeRepository,
                tradeExecutionRepository,
                journalEntryRepository,
                orderRepository,
                historyRepository,
                walletService,
                holdingService
        );

        buyer = new User("buyer@example.com", "hash", "Buyer");
        ReflectionTestUtils.setField(buyer, "id", BUYER_ID);

        seller = new User("seller@example.com", "hash", "Seller");
        ReflectionTestUtils.setField(seller, "id", SELLER_ID);

        asset = new Asset("AAPL", "Apple Inc.", AssetType.EQUITY, "USD", 4, 2, 4, new BigDecimal("185.00"), true);
        ReflectionTestUtils.setField(asset, "id", ASSET_ID);

        buyerWallet = new Wallet(buyer, "USD");
        sellerWallet = new Wallet(seller, "USD");
        buyerHolding = new AssetHolding(buyer, asset);
        sellerHolding = new AssetHolding(seller, asset);

        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(tradeRepository.saveAndFlush(any(Trade.class))).thenAnswer(inv -> {
            Trade t = inv.getArgument(0);
            ReflectionTestUtils.setField(t, "id", TRADE_ID);
            return t;
        });
        when(tradeExecutionRepository.saveAndFlush(any(TradeExecution.class))).thenAnswer(inv -> inv.getArgument(0));
        when(journalEntryRepository.saveAllAndFlush(anyList())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("Self-trade attempt is rejected immediately at settlement boundary")
    void rejectsSelfTrade() {
        Order selfBuy = Order.createBuyLimit(
                buyer, asset, new BigDecimal("1.0000"), new BigDecimal("100.00"),
                new BigDecimal("100.0000"), new BigDecimal("0.1000"), "self-buy"
        );
        ReflectionTestUtils.setField(selfBuy, "id", BUY_ORDER_ID);
        selfBuy.markOpen();

        Order selfSell = Order.createSell(
                buyer, asset, OrderType.LIMIT, new BigDecimal("1.0000"), new BigDecimal("100.00"), "self-sell"
        );
        ReflectionTestUtils.setField(selfSell, "id", SELL_ORDER_ID);
        selfSell.markOpen();

        assertThrows(IllegalStateException.class, () -> settlementService.settleTrade(
                asset, selfBuy, selfSell, selfBuy, selfSell,
                buyerWallet, sellerWallet, buyerHolding, sellerHolding,
                new BigDecimal("1.0000"), new BigDecimal("100.00"),
                new BigDecimal("100.0000"), new BigDecimal("0.1000"), new BigDecimal("0.1000"),
                10, 2
        ));
        verifyNoInteractions(tradeRepository, journalEntryRepository, walletService, holdingService);
    }

    @Test
    @DisplayName("Bilateral settlement with price improvement records balanced journal, fees, and reservation release")
    void settlesWithPriceImprovementAndBalancedJournal() {
        // Buyer limit at 110 (reserves 110 + 0.11 = 110.11), matches seller maker at 100
        Order buyOrder = Order.createBuyLimit(
                buyer, asset, new BigDecimal("1.0000"), new BigDecimal("110.00"),
                new BigDecimal("110.0000"), new BigDecimal("0.1100"), "buy-1"
        );
        ReflectionTestUtils.setField(buyOrder, "id", BUY_ORDER_ID);
        buyOrder.markOpen();

        Order sellOrder = Order.createSell(
                seller, asset, OrderType.LIMIT, new BigDecimal("1.0000"), new BigDecimal("100.00"), "sell-1"
        );
        ReflectionTestUtils.setField(sellOrder, "id", SELL_ORDER_ID);
        sellOrder.markOpen();

        Trade settled = settlementService.settleTrade(
                asset, buyOrder, sellOrder, buyOrder, sellOrder,
                buyerWallet, sellerWallet, buyerHolding, sellerHolding,
                new BigDecimal("1.0000"), new BigDecimal("100.00"),
                new BigDecimal("100.0000"), new BigDecimal("0.1000"), new BigDecimal("0.1000"),
                10, 2
        );

        assertEquals(OrderStatus.FILLED, buyOrder.getStatus());
        assertEquals(OrderStatus.FILLED, sellOrder.getStatus());
        assertEquals(0, new BigDecimal("100.0000").compareTo(settled.getQuoteAmount()));
        assertEquals(0, new BigDecimal("0.1000").compareTo(settled.getBuyerFeeAmount()));
        assertEquals(0, new BigDecimal("0.1000").compareTo(settled.getSellerFeeAmount()));

        verify(walletService).debitReservedForSettlement(
                eq(buyerWallet), eq(new BigDecimal("100.0000")), eq("TRADE_PRINCIPAL"), eq(TRADE_ID.toString()), anyString());
        verify(walletService).debitReservedForSettlement(
                eq(buyerWallet), eq(new BigDecimal("0.1000")), eq("TRADE_BUYER_FEE"), eq(TRADE_ID.toString()), anyString());
        // Excess = 110.11 - 100.10 = 10.01
        verify(walletService).releaseExcessReservationForSettlement(
                eq(buyerWallet), eq(new BigDecimal("10.0100")), eq("TRADE_EXCESS_RELEASE"), eq(TRADE_ID.toString()), anyString());
        verify(walletService).creditSettlement(
                eq(sellerWallet), eq(new BigDecimal("99.9000")), eq("TRADE"), eq(TRADE_ID.toString()), anyString());

        verify(holdingService).debitReservedForSettlement(
                eq(sellerHolding), eq(new BigDecimal("1.00000000")), eq(SELLER_ID), eq("TRADE"), eq(TRADE_ID.toString()), anyString());
        verify(holdingService).creditSettlement(
                eq(buyerHolding), eq(new BigDecimal("1.00000000")), eq(BUYER_ID), eq("TRADE"), eq(TRADE_ID.toString()), anyString());

        verify(tradeExecutionRepository, times(2)).saveAndFlush(any(TradeExecution.class));
        verify(historyRepository, times(2)).saveAndFlush(any(OrderStatusHistory.class));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AccountingJournalEntry>> journalCaptor = ArgumentCaptor.forClass(List.class);
        verify(journalEntryRepository).saveAllAndFlush(journalCaptor.capture());
        List<AccountingJournalEntry> entries = journalCaptor.getValue();
        assertEquals(10, entries.size());

        assertTrue(entries.stream().anyMatch(e ->
                e.getCategory() == AccountingCategory.BUYER_FEE
                        && e.getAccountType() == AccountingAccountType.PLATFORM_FEE_REVENUE
                        && e.getEntrySide() == AccountingEntrySide.CREDIT
                        && e.getAmount().compareTo(new BigDecimal("0.1000")) == 0));
        assertTrue(entries.stream().anyMatch(e ->
                e.getCategory() == AccountingCategory.SELLER_FEE
                        && e.getAccountType() == AccountingAccountType.PLATFORM_FEE_REVENUE
                        && e.getEntrySide() == AccountingEntrySide.CREDIT
                        && e.getAmount().compareTo(new BigDecimal("0.1000")) == 0));
        assertTrue(entries.stream().anyMatch(e ->
                e.getCategory() == AccountingCategory.RESERVATION_RELEASE
                        && e.getEntrySide() == AccountingEntrySide.CREDIT
                        && e.getAmount().compareTo(new BigDecimal("10.0100")) == 0));
    }
}
