package com.securetrade.trade.service;

import com.securetrade.asset.domain.Asset;
import com.securetrade.common.util.MoneyUtils;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.holding.service.AssetHoldingService;
import com.securetrade.order.domain.Order;
import com.securetrade.order.domain.OrderSide;
import com.securetrade.order.domain.OrderStatus;
import com.securetrade.order.domain.OrderStatusHistory;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Executes atomic bilateral settlement for a single matched trade.
 * Callers must already hold pessimistic locks in global hierarchy order on the
 * participating asset, orders, wallets, and asset holdings.
 */
@Service
public class TradeSettlementService {

    private final TradeRepository tradeRepository;
    private final TradeExecutionRepository tradeExecutionRepository;
    private final AccountingJournalEntryRepository journalEntryRepository;
    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository orderStatusHistoryRepository;
    private final WalletService walletService;
    private final AssetHoldingService assetHoldingService;

    public TradeSettlementService(
            TradeRepository tradeRepository,
            TradeExecutionRepository tradeExecutionRepository,
            AccountingJournalEntryRepository journalEntryRepository,
            OrderRepository orderRepository,
            OrderStatusHistoryRepository orderStatusHistoryRepository,
            WalletService walletService,
            AssetHoldingService assetHoldingService
    ) {
        this.tradeRepository = tradeRepository;
        this.tradeExecutionRepository = tradeExecutionRepository;
        this.journalEntryRepository = journalEntryRepository;
        this.orderRepository = orderRepository;
        this.orderStatusHistoryRepository = orderStatusHistoryRepository;
        this.walletService = walletService;
        this.assetHoldingService = assetHoldingService;
    }

    @Transactional
    public Trade settleTrade(
            Asset asset,
            Order buyOrder,
            Order sellOrder,
            Order takerOrder,
            Order makerOrder,
            Wallet buyerWallet,
            Wallet sellerWallet,
            AssetHolding buyerHolding,
            AssetHolding sellerHolding,
            BigDecimal execQty,
            BigDecimal execPrice,
            BigDecimal quoteAmount,
            BigDecimal requestedBuyerFee,
            BigDecimal requestedSellerFee,
            int feeBps,
            int quoteScale
    ) {
        Objects.requireNonNull(asset, "Asset must not be null");
        Objects.requireNonNull(buyOrder, "Buy order must not be null");
        Objects.requireNonNull(sellOrder, "Sell order must not be null");
        Objects.requireNonNull(takerOrder, "Taker order must not be null");
        Objects.requireNonNull(makerOrder, "Maker order must not be null");
        Objects.requireNonNull(buyerWallet, "Buyer wallet must not be null");
        Objects.requireNonNull(sellerWallet, "Seller wallet must not be null");
        Objects.requireNonNull(buyerHolding, "Buyer holding must not be null");
        Objects.requireNonNull(sellerHolding, "Seller holding must not be null");

        UUID buyerUserId = buyOrder.getUser().getId();
        UUID sellerUserId = sellOrder.getUser().getId();
        if (Objects.equals(buyerUserId, sellerUserId)) {
            throw new IllegalStateException("Self-trading is prohibited");
        }

        BigDecimal normalizedQty = AssetHolding.normalizeQuantityForStorage(execQty);
        BigDecimal normalizedQuote = MoneyUtils.normalizePositive(quoteAmount);
        BigDecimal normalizedSellerFee = MoneyUtils.normalizeNonNegative(requestedSellerFee);
        if (normalizedSellerFee.compareTo(normalizedQuote) > 0) {
            throw new IllegalStateException("Seller fee cannot exceed gross quote proceeds");
        }

        OrderStatus buyPrevStatus = buyOrder.getStatus();
        OrderStatus sellPrevStatus = sellOrder.getStatus();

        Order.BuyFillAdjustment buyAdjustment = buyOrder.applyBuyFill(
                normalizedQty,
                normalizedQuote,
                requestedBuyerFee,
                feeBps,
                quoteScale
        );
        BigDecimal actualBuyerFee = buyAdjustment.actualBuyerFee();
        BigDecimal excessQuoteReleased = buyAdjustment.excessQuoteReleased();

        sellOrder.applySellFill(normalizedQty, normalizedQuote, normalizedSellerFee);

        Order savedBuyOrder = orderRepository.saveAndFlush(buyOrder);
        Order savedSellOrder = orderRepository.saveAndFlush(sellOrder);

        recordStatusChangeIfNeeded(savedBuyOrder, buyPrevStatus, normalizedQty, execPrice);
        recordStatusChangeIfNeeded(savedSellOrder, sellPrevStatus, normalizedQty, execPrice);

        Order savedTaker = Objects.equals(takerOrder.getId(), savedBuyOrder.getId()) ? savedBuyOrder : savedSellOrder;
        Order savedMaker = Objects.equals(makerOrder.getId(), savedBuyOrder.getId()) ? savedBuyOrder : savedSellOrder;

        Trade trade = tradeRepository.saveAndFlush(new Trade(
                asset,
                savedBuyOrder,
                savedSellOrder,
                savedTaker,
                savedMaker,
                execPrice,
                normalizedQty,
                normalizedQuote,
                actualBuyerFee,
                normalizedSellerFee
        ));
        String tradeRef = trade.getId().toString();

        tradeExecutionRepository.saveAndFlush(new TradeExecution(
                trade,
                savedBuyOrder,
                OrderSide.BUY,
                normalizedQty,
                execPrice,
                normalizedQuote,
                actualBuyerFee
        ));
        tradeExecutionRepository.saveAndFlush(new TradeExecution(
                trade,
                savedSellOrder,
                OrderSide.SELL,
                normalizedQty,
                execPrice,
                normalizedQuote,
                normalizedSellerFee
        ));

        // 1. Buyer wallet reserved debits and any price-improvement / cap excess release
        walletService.debitReservedForSettlement(
                buyerWallet,
                normalizedQuote,
                "TRADE_PRINCIPAL",
                tradeRef,
                "Buyer trade principal settlement for " + asset.getSymbol()
        );
        if (actualBuyerFee.compareTo(BigDecimal.ZERO) > 0) {
            walletService.debitReservedForSettlement(
                    buyerWallet,
                    actualBuyerFee,
                    "TRADE_BUYER_FEE",
                    tradeRef,
                    "Buyer trading fee for " + asset.getSymbol()
            );
        }
        if (excessQuoteReleased.compareTo(BigDecimal.ZERO) > 0) {
            walletService.releaseExcessReservationForSettlement(
                    buyerWallet,
                    excessQuoteReleased,
                    "TRADE_EXCESS_RELEASE",
                    tradeRef,
                    "Release excess quote reservation for " + asset.getSymbol()
            );
        }

        // 2. Seller wallet net proceeds credit (gross principal minus seller fee)
        BigDecimal sellerNetProceeds = normalizedQuote.subtract(normalizedSellerFee)
                .setScale(MoneyUtils.MONEY_SCALE, RoundingMode.UNNECESSARY);
        if (sellerNetProceeds.compareTo(BigDecimal.ZERO) > 0) {
            walletService.creditSettlement(
                    sellerWallet,
                    sellerNetProceeds,
                    "TRADE",
                    tradeRef,
                    "Seller trade net proceeds for " + asset.getSymbol()
            );
        }

        // 3. Asset holding settlement delivery: seller reserved -> buyer available
        assetHoldingService.debitReservedForSettlement(
                sellerHolding,
                normalizedQty,
                sellerUserId,
                "TRADE",
                tradeRef,
                "Deliver sold " + asset.getSymbol() + " quantity"
        );
        assetHoldingService.creditSettlement(
                buyerHolding,
                normalizedQty,
                buyerUserId,
                "TRADE",
                tradeRef,
                "Receive bought " + asset.getSymbol() + " quantity"
        );

        // 4. Balanced double-entry accounting journal entries
        List<AccountingJournalEntry> journalEntries = buildAndValidateJournalEntries(
                trade,
                asset,
                savedBuyOrder,
                savedSellOrder,
                buyerUserId,
                sellerUserId,
                normalizedQty,
                normalizedQuote,
                actualBuyerFee,
                normalizedSellerFee,
                excessQuoteReleased
        );
        journalEntryRepository.saveAllAndFlush(journalEntries);

        return trade;
    }

    private void recordStatusChangeIfNeeded(
            Order order,
            OrderStatus previousStatus,
            BigDecimal execQty,
            BigDecimal execPrice
    ) {
        if (previousStatus != order.getStatus()) {
            orderStatusHistoryRepository.saveAndFlush(new OrderStatusHistory(
                    order,
                    previousStatus,
                    order.getStatus(),
                    "Matched " + execQty.toPlainString() + " at " + execPrice.toPlainString()
            ));
        }
    }

    private List<AccountingJournalEntry> buildAndValidateJournalEntries(
            Trade trade,
            Asset asset,
            Order buyOrder,
            Order sellOrder,
            UUID buyerUserId,
            UUID sellerUserId,
            BigDecimal execQty,
            BigDecimal quoteAmount,
            BigDecimal buyerFee,
            BigDecimal sellerFee,
            BigDecimal excessQuoteReleased
    ) {
        String quoteCurrency = asset.getQuoteCurrency();
        String assetSymbol = asset.getSymbol();
        List<AccountingJournalEntry> entries = new ArrayList<>();

        // Principal settlement: buyer reserved -> seller available
        entries.add(new AccountingJournalEntry(
                trade,
                AccountingAccountType.USER_WALLET_RESERVED,
                buyerUserId,
                quoteCurrency,
                AccountingEntrySide.DEBIT,
                quoteAmount,
                AccountingCategory.PRINCIPAL_SETTLEMENT,
                buyOrder.getId(),
                "Buyer principal debit for trade " + trade.getId()
        ));
        entries.add(new AccountingJournalEntry(
                trade,
                AccountingAccountType.USER_WALLET_AVAILABLE,
                sellerUserId,
                quoteCurrency,
                AccountingEntrySide.CREDIT,
                quoteAmount,
                AccountingCategory.PRINCIPAL_SETTLEMENT,
                sellOrder.getId(),
                "Seller gross principal credit for trade " + trade.getId()
        ));

        // Buyer fee: buyer reserved -> platform fee revenue
        if (buyerFee.compareTo(BigDecimal.ZERO) > 0) {
            entries.add(new AccountingJournalEntry(
                    trade,
                    AccountingAccountType.USER_WALLET_RESERVED,
                    buyerUserId,
                    quoteCurrency,
                    AccountingEntrySide.DEBIT,
                    buyerFee,
                    AccountingCategory.BUYER_FEE,
                    buyOrder.getId(),
                    "Buyer trading fee debit"
            ));
            entries.add(new AccountingJournalEntry(
                    trade,
                    AccountingAccountType.PLATFORM_FEE_REVENUE,
                    null,
                    quoteCurrency,
                    AccountingEntrySide.CREDIT,
                    buyerFee,
                    AccountingCategory.BUYER_FEE,
                    buyOrder.getId(),
                    "Platform revenue from buyer trading fee"
            ));
        }

        // Seller fee: seller proceeds -> platform fee revenue
        if (sellerFee.compareTo(BigDecimal.ZERO) > 0) {
            entries.add(new AccountingJournalEntry(
                    trade,
                    AccountingAccountType.USER_WALLET_AVAILABLE,
                    sellerUserId,
                    quoteCurrency,
                    AccountingEntrySide.DEBIT,
                    sellerFee,
                    AccountingCategory.SELLER_FEE,
                    sellOrder.getId(),
                    "Seller trading fee debit"
            ));
            entries.add(new AccountingJournalEntry(
                    trade,
                    AccountingAccountType.PLATFORM_FEE_REVENUE,
                    null,
                    quoteCurrency,
                    AccountingEntrySide.CREDIT,
                    sellerFee,
                    AccountingCategory.SELLER_FEE,
                    sellOrder.getId(),
                    "Platform revenue from seller trading fee"
            ));
        }

        // Asset delivery: seller reserved holding -> buyer available holding
        entries.add(new AccountingJournalEntry(
                trade,
                AccountingAccountType.USER_HOLDING_RESERVED,
                sellerUserId,
                assetSymbol,
                AccountingEntrySide.DEBIT,
                execQty,
                AccountingCategory.ASSET_DELIVERY,
                sellOrder.getId(),
                "Seller asset delivery debit"
        ));
        entries.add(new AccountingJournalEntry(
                trade,
                AccountingAccountType.USER_HOLDING_AVAILABLE,
                buyerUserId,
                assetSymbol,
                AccountingEntrySide.CREDIT,
                execQty,
                AccountingCategory.ASSET_DELIVERY,
                buyOrder.getId(),
                "Buyer asset delivery credit"
        ));

        // Internal reservation release on buyer price improvement / BUY MARKET final fill cap remainder
        if (excessQuoteReleased.compareTo(BigDecimal.ZERO) > 0) {
            entries.add(new AccountingJournalEntry(
                    trade,
                    AccountingAccountType.USER_WALLET_RESERVED,
                    buyerUserId,
                    quoteCurrency,
                    AccountingEntrySide.DEBIT,
                    excessQuoteReleased,
                    AccountingCategory.RESERVATION_RELEASE,
                    buyOrder.getId(),
                    "Release excess buyer reservation to available wallet"
            ));
            entries.add(new AccountingJournalEntry(
                    trade,
                    AccountingAccountType.USER_WALLET_AVAILABLE,
                    buyerUserId,
                    quoteCurrency,
                    AccountingEntrySide.CREDIT,
                    excessQuoteReleased,
                    AccountingCategory.RESERVATION_RELEASE,
                    buyOrder.getId(),
                    "Credit excess buyer reservation back to available wallet"
            ));
        }

        verifyEntriesBalanced(entries);
        return entries;
    }

    private void verifyEntriesBalanced(List<AccountingJournalEntry> entries) {
        Map<String, BigDecimal> instrumentBalance = new HashMap<>();
        Map<AccountingCategory, BigDecimal> categoryBalance = new EnumMap<>(AccountingCategory.class);

        for (AccountingJournalEntry entry : entries) {
            BigDecimal signed = entry.getEntrySide() == AccountingEntrySide.DEBIT
                    ? entry.getAmount()
                    : entry.getAmount().negate();
            instrumentBalance.merge(entry.getInstrumentCode(), signed, BigDecimal::add);
            categoryBalance.merge(entry.getCategory(), signed, BigDecimal::add);
        }

        for (Map.Entry<String, BigDecimal> e : instrumentBalance.entrySet()) {
            if (e.getValue().compareTo(BigDecimal.ZERO) != 0) {
                throw new IllegalStateException("Accounting journal unbalanced for instrument " + e.getKey());
            }
        }
        for (Map.Entry<AccountingCategory, BigDecimal> e : categoryBalance.entrySet()) {
            if (e.getValue().compareTo(BigDecimal.ZERO) != 0) {
                throw new IllegalStateException("Accounting journal unbalanced for category " + e.getKey());
            }
        }
    }
}
