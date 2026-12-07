package com.securetrade.trade.service;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.repository.AssetRepository;
import com.securetrade.common.util.MoneyUtils;
import com.securetrade.config.TradingProperties;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.holding.repository.AssetHoldingRepository;
import com.securetrade.holding.service.AssetHoldingService;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.order.domain.Order;
import com.securetrade.order.domain.OrderSide;
import com.securetrade.order.domain.OrderStatus;
import com.securetrade.order.domain.OrderStatusHistory;
import com.securetrade.order.domain.OrderType;
import com.securetrade.order.repository.OrderRepository;
import com.securetrade.order.repository.OrderStatusHistoryRepository;
import com.securetrade.trade.domain.MatchingJob;
import com.securetrade.trade.domain.MatchingJobStatus;
import com.securetrade.trade.repository.MatchingJobRepository;
import com.securetrade.wallet.domain.Wallet;
import com.securetrade.wallet.repository.WalletRepository;
import com.securetrade.wallet.service.WalletService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Deterministic price-time priority matching engine with strict global lock ordering:
 * Level 1: Asset -> Level 2: MatchingJob & Orders (id ASC) ->
 * Level 3: Participant Users if missing wallet/holding (id ASC) ->
 * Level 4: Wallets (id ASC) -> Level 5: AssetHoldings (id ASC) -> Level 6: Append-only writes.
 */
@Service
public class MatchingEngineService {

    private static final BigDecimal BPS_DIVISOR = BigDecimal.valueOf(10_000L);

    private final MatchingJobRepository matchingJobRepository;
    private final AssetRepository assetRepository;
    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository orderStatusHistoryRepository;
    private final WalletRepository walletRepository;
    private final AssetHoldingRepository assetHoldingRepository;
    private final UserRepository userRepository;
    private final WalletService walletService;
    private final AssetHoldingService assetHoldingService;
    private final TradeSettlementService tradeSettlementService;
    private final TradingProperties tradingProperties;

    public MatchingEngineService(
            MatchingJobRepository matchingJobRepository,
            AssetRepository assetRepository,
            OrderRepository orderRepository,
            OrderStatusHistoryRepository orderStatusHistoryRepository,
            WalletRepository walletRepository,
            AssetHoldingRepository assetHoldingRepository,
            UserRepository userRepository,
            WalletService walletService,
            AssetHoldingService assetHoldingService,
            TradeSettlementService tradeSettlementService,
            TradingProperties tradingProperties
    ) {
        this.matchingJobRepository = matchingJobRepository;
        this.assetRepository = assetRepository;
        this.orderRepository = orderRepository;
        this.orderStatusHistoryRepository = orderStatusHistoryRepository;
        this.walletRepository = walletRepository;
        this.assetHoldingRepository = assetHoldingRepository;
        this.userRepository = userRepository;
        this.walletService = walletService;
        this.assetHoldingService = assetHoldingService;
        this.tradeSettlementService = tradeSettlementService;
        this.tradingProperties = tradingProperties;
    }

    /**
     * Executes durable matching for an order job. Idempotent across retries and safe against
     * duplicate concurrent triggers via Level 1 Asset lock and MatchingJob state transitions.
     *
     * @return true if matching completed or made final progress; false if already finished or skipped
     */
    @Transactional
    public boolean processMatchingJob(UUID orderId) {
        Objects.requireNonNull(orderId, "Order ID must not be null");

        Optional<UUID> assetIdOpt = matchingJobRepository.findAssetIdByOrderId(orderId);
        if (assetIdOpt.isEmpty()) {
            return false;
        }
        UUID assetId = assetIdOpt.get();

        // Level 1 lock: single asset matching mutex
        Asset asset = assetRepository.findByIdForUpdate(assetId)
                .orElseThrow(() -> new IllegalStateException("Asset not found for matching job: " + assetId));

        // Level 2a lock: matching job row
        MatchingJob job = matchingJobRepository.findByOrderIdForUpdate(orderId).orElse(null);
        if (job == null || job.getStatus() == MatchingJobStatus.COMPLETED || job.getStatus() == MatchingJobStatus.FAILED) {
            return false;
        }

        job.markProcessing();
        matchingJobRepository.saveAndFlush(job);

        OrderRepository.OrderMatchSnapshot takerSnapshot = orderRepository.findOrderMatchSnapshotById(orderId).orElse(null);
        if (takerSnapshot == null || !takerSnapshot.isCancellable()
                || takerSnapshot.remainingQuantity().compareTo(BigDecimal.ZERO) <= 0) {
            job.markCompleted();
            matchingJobRepository.saveAndFlush(job);
            return false;
        }

        List<UUID> candidateMakerIds = asset.isActive()
                ? findCandidateMakerIds(asset, takerSnapshot)
                : List.of();

        // Short-circuit if resting LIMIT order has no opposing liquidity and asset is active
        if (asset.isActive() && takerSnapshot.orderType() == OrderType.LIMIT && candidateMakerIds.isEmpty()) {
            job.markCompleted();
            matchingJobRepository.saveAndFlush(job);
            return true;
        }

        // Level 2b lock: taker + candidate opposing orders in ascending id order
        Set<UUID> orderIdSet = new LinkedHashSet<>();
        orderIdSet.add(orderId);
        orderIdSet.addAll(candidateMakerIds);
        List<UUID> sortedOrderIds = orderIdSet.stream().sorted().toList();

        Map<UUID, Order> lockedOrdersById = orderRepository.findAllByIdInForUpdateOrderByIdAsc(sortedOrderIds)
                .stream()
                .collect(Collectors.toMap(Order::getId, Function.identity()));

        Order takerOrder = lockedOrdersById.get(orderId);
        if (takerOrder == null || !takerOrder.isCancellable()
                || takerOrder.getRemainingQuantity().compareTo(BigDecimal.ZERO) <= 0) {
            job.markCompleted();
            matchingJobRepository.saveAndFlush(job);
            return false;
        }

        List<Order> eligibleMakers = new ArrayList<>();
        Set<UUID> participantUserIds = new LinkedHashSet<>();
        participantUserIds.add(takerOrder.getUser().getId());

        if (asset.isActive()) {
            for (UUID makerId : candidateMakerIds) {
                Order maker = lockedOrdersById.get(makerId);
                if (maker == null || !maker.isCancellable()) {
                    continue;
                }
                if (maker.getRemainingQuantity().compareTo(BigDecimal.ZERO) <= 0) {
                    continue;
                }
                if (Objects.equals(maker.getUser().getId(), takerOrder.getUser().getId())) {
                    continue;
                }
                eligibleMakers.add(maker);
                participantUserIds.add(maker.getUser().getId());
            }
        }

        if (eligibleMakers.isEmpty() && takerOrder.getOrderType() != OrderType.MARKET) {
            job.markCompleted();
            matchingJobRepository.saveAndFlush(job);
            return true;
        }

        // Ensure wallets/holdings exist using Level 3 sorted User locks before acquiring Level 4 Wallet & Level 5 Holding locks
        ParticipantLocks locks = prepareAndLockParticipants(asset, participantUserIds);

        int feeBps = tradingProperties.feeBps();
        int quoteScale = asset.getQuoteCurrencyPrecision();

        for (Order makerOrder : eligibleMakers) {
            if (!takerOrder.isCancellable() || takerOrder.getRemainingQuantity().compareTo(BigDecimal.ZERO) <= 0) {
                break;
            }
            if (!makerOrder.isCancellable() || makerOrder.getRemainingQuantity().compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }

            Order buyOrder = (takerOrder.getSide() == OrderSide.BUY) ? takerOrder : makerOrder;
            Order sellOrder = (takerOrder.getSide() == OrderSide.SELL) ? takerOrder : makerOrder;

            // Resting maker price execution policy
            BigDecimal executionPrice = makerOrder.getLimitPrice();
            if (!pricesCross(buyOrder, sellOrder, executionPrice)) {
                break;
            }

            FillQuotePlan plan = computeFillPlan(asset, buyOrder, sellOrder, executionPrice, feeBps, quoteScale);
            if (plan == null) {
                if (buyOrder.getOrderType() == OrderType.MARKET) {
                    // BUY MARKET remaining maxQuoteAmount budget cannot afford another minimum unit at this price
                    break;
                }
                continue;
            }

            tradeSettlementService.settleTrade(
                    asset,
                    buyOrder,
                    sellOrder,
                    takerOrder,
                    makerOrder,
                    locks.walletsByUserId().get(buyOrder.getUser().getId()),
                    locks.walletsByUserId().get(sellOrder.getUser().getId()),
                    locks.holdingsByUserId().get(buyOrder.getUser().getId()),
                    locks.holdingsByUserId().get(sellOrder.getUser().getId()),
                    plan.execQty(),
                    executionPrice,
                    plan.quoteAmount(),
                    plan.requestedBuyerFee(),
                    plan.sellerFee(),
                    feeBps,
                    quoteScale
            );
        }

        // MARKET orders are strictly Immediate-or-Cancel (never rest on book)
        if (takerOrder.getOrderType() == OrderType.MARKET && takerOrder.isCancellable()) {
            cancelMarketRemainder(asset, takerOrder, locks);
        }

        job.markCompleted();
        matchingJobRepository.saveAndFlush(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordMatchingFailure(UUID orderId, Throwable error) {
        if (orderId == null) {
            return;
        }
        Optional<UUID> assetIdOpt = matchingJobRepository.findAssetIdByOrderId(orderId);
        if (assetIdOpt.isEmpty()) {
            return;
        }
        Asset asset = assetRepository.findByIdForUpdate(assetIdOpt.get()).orElse(null);
        if (asset == null) {
            return;
        }
        MatchingJob job = matchingJobRepository.findByOrderIdForUpdate(orderId).orElse(null);
        if (job == null || job.getStatus() == MatchingJobStatus.COMPLETED || job.getStatus() == MatchingJobStatus.FAILED) {
            return;
        }

        int nextAttemptNumber = job.getAttemptCount() + 1;
        long backoffSeconds = Math.min(60L, 1L << Math.min(nextAttemptNumber, 5));
        String message = error != null ? error.getMessage() : "Matching failure";
        job.recordFailure(message, OffsetDateTime.now().plusSeconds(backoffSeconds));
        matchingJobRepository.saveAndFlush(job);
    }

    private List<UUID> findCandidateMakerIds(Asset asset, OrderRepository.OrderMatchSnapshot takerSnapshot) {
        if (takerSnapshot.side() == OrderSide.BUY) {
            BigDecimal maxLimit = takerSnapshot.orderType() == OrderType.LIMIT ? takerSnapshot.limitPrice() : null;
            return orderRepository.findMatchingSellOrderIds(asset.getId(), takerSnapshot.userId(), maxLimit);
        } else {
            BigDecimal minLimit = takerSnapshot.orderType() == OrderType.LIMIT ? takerSnapshot.limitPrice() : null;
            return orderRepository.findMatchingBuyOrderIds(asset.getId(), takerSnapshot.userId(), minLimit);
        }
    }

    private ParticipantLocks prepareAndLockParticipants(Asset asset, Set<UUID> participantUserIds) {
        String quoteCurrency = asset.getQuoteCurrency();
        UUID assetId = asset.getId();

        List<UUID> missingContainerUsers = new ArrayList<>();
        for (UUID uid : participantUserIds) {
            boolean hasWallet = walletRepository.findIdByUserIdAndCurrency(uid, quoteCurrency).isPresent();
            boolean hasHolding = assetHoldingRepository.findIdByUserIdAndAssetId(uid, assetId).isPresent();
            if (!hasWallet || !hasHolding) {
                missingContainerUsers.add(uid);
            }
        }

        if (!missingContainerUsers.isEmpty()) {
            List<UUID> sortedMissingUsers = missingContainerUsers.stream().distinct().sorted().toList();
            List<User> lockedUsers = userRepository.findAllByIdInForUpdateOrderByIdAsc(sortedMissingUsers);
            for (User user : lockedUsers) {
                if (walletRepository.findIdByUserIdAndCurrency(user.getId(), quoteCurrency).isEmpty()) {
                    walletRepository.saveAndFlush(new Wallet(user, quoteCurrency));
                }
                if (assetHoldingRepository.findIdByUserIdAndAssetId(user.getId(), assetId).isEmpty()) {
                    assetHoldingRepository.saveAndFlush(new AssetHolding(user, asset));
                }
            }
        }

        List<UUID> walletIds = new ArrayList<>(participantUserIds.size());
        List<UUID> holdingIds = new ArrayList<>(participantUserIds.size());
        for (UUID uid : participantUserIds) {
            UUID walletId = walletRepository.findIdByUserIdAndCurrency(uid, quoteCurrency)
                    .orElseThrow(() -> new IllegalStateException("Wallet missing for participant " + uid));
            UUID holdingId = assetHoldingRepository.findIdByUserIdAndAssetId(uid, assetId)
                    .orElseThrow(() -> new IllegalStateException("Asset holding missing for participant " + uid));
            walletIds.add(walletId);
            holdingIds.add(holdingId);
        }

        List<UUID> sortedWalletIds = walletIds.stream().distinct().sorted().toList();
        List<UUID> sortedHoldingIds = holdingIds.stream().distinct().sorted().toList();

        Map<UUID, Wallet> walletsByUserId = walletRepository.findAllByIdInForUpdateOrderByIdAsc(sortedWalletIds)
                .stream()
                .collect(Collectors.toMap(w -> w.getUser().getId(), Function.identity()));

        Map<UUID, AssetHolding> holdingsByUserId = assetHoldingRepository.findAllByIdInForUpdateOrderByIdAsc(sortedHoldingIds)
                .stream()
                .collect(Collectors.toMap(h -> h.getUser().getId(), Function.identity()));

        return new ParticipantLocks(walletsByUserId, holdingsByUserId);
    }

    private boolean pricesCross(Order buyOrder, Order sellOrder, BigDecimal executionPrice) {
        if (buyOrder.getOrderType() == OrderType.LIMIT && buyOrder.getLimitPrice().compareTo(executionPrice) < 0) {
            return false;
        }
        if (sellOrder.getOrderType() == OrderType.LIMIT && sellOrder.getLimitPrice().compareTo(executionPrice) > 0) {
            return false;
        }
        return true;
    }

    private FillQuotePlan computeFillPlan(
            Asset asset,
            Order buyOrder,
            Order sellOrder,
            BigDecimal executionPrice,
            int feeBps,
            int quoteScale
    ) {
        BigDecimal maxQty = buyOrder.getRemainingQuantity().min(sellOrder.getRemainingQuantity());
        if (maxQty.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }

        BigDecimal execQty = maxQty;
        if (buyOrder.getOrderType() == OrderType.MARKET) {
            BigDecimal remainingBudget = buyOrder.getTotalReservedQuoteAmount();
            BigDecimal fullQuote = computeBuyQuoteForQty(buyOrder, maxQty, executionPrice, quoteScale);
            if (fullQuote != null) {
                BigDecimal fullFee = computeCumulativeFeeDelta(
                        buyOrder.getCumulativeQuoteAmount(),
                        buyOrder.getCumulativeFeeAmount(),
                        fullQuote,
                        feeBps,
                        quoteScale
                );
                if (fullQuote.add(fullFee).compareTo(remainingBudget) > 0) {
                    BigDecimal maxPrincipal = remainingBudget.multiply(BPS_DIVISOR)
                            .divide(BigDecimal.valueOf(10_000L + feeBps), quoteScale, RoundingMode.FLOOR);
                    if (maxPrincipal.compareTo(BigDecimal.ZERO) <= 0) {
                        return null;
                    }
                    BigDecimal affordableQty = maxPrincipal
                            .divide(executionPrice, asset.getQuantityPrecision(), RoundingMode.FLOOR)
                            .setScale(AssetHolding.QUANTITY_SCALE, RoundingMode.UNNECESSARY);
                    execQty = affordableQty.min(maxQty);
                }
            } else {
                execQty = BigDecimal.ZERO;
            }
        }

        if (execQty.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }

        BigDecimal quoteAmount = computeBuyQuoteForQty(buyOrder, execQty, executionPrice, quoteScale);
        if (quoteAmount == null || quoteAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }

        if (buyOrder.getOrderType() == OrderType.MARKET && quoteAmount.compareTo(buyOrder.getTotalReservedQuoteAmount()) > 0) {
            quoteAmount = execQty.multiply(executionPrice).setScale(quoteScale, RoundingMode.FLOOR);
            if (quoteAmount.compareTo(BigDecimal.ZERO) <= 0
                    || quoteAmount.compareTo(buyOrder.getTotalReservedQuoteAmount()) > 0) {
                return null;
            }
        }

        BigDecimal requestedBuyerFee = computeCumulativeFeeDelta(
                buyOrder.getCumulativeQuoteAmount(),
                buyOrder.getCumulativeFeeAmount(),
                quoteAmount,
                feeBps,
                quoteScale
        );
        BigDecimal sellerFee = computeCumulativeFeeDelta(
                sellOrder.getCumulativeQuoteAmount(),
                sellOrder.getCumulativeFeeAmount(),
                quoteAmount,
                feeBps,
                quoteScale
        );

        return new FillQuotePlan(execQty, quoteAmount, requestedBuyerFee, sellerFee);
    }

    private BigDecimal computeBuyQuoteForQty(
            Order buyOrder,
            BigDecimal execQty,
            BigDecimal executionPrice,
            int quoteScale
    ) {
        BigDecimal rawNotional = execQty.multiply(executionPrice);
        BigDecimal halfUpQuote = rawNotional.setScale(quoteScale, RoundingMode.HALF_UP);
        if (halfUpQuote.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }

        if (buyOrder.getOrderType() == OrderType.LIMIT) {
            BigDecimal newRemaining = buyOrder.getRemainingQuantity().subtract(execQty);
            BigDecimal requiredRemainingTotal;
            if (newRemaining.compareTo(BigDecimal.ZERO) == 0) {
                requiredRemainingTotal = BigDecimal.ZERO;
            } else {
                int feeBps = tradingProperties.feeBps();
                BigDecimal remQuote = newRemaining.multiply(buyOrder.getLimitPrice())
                        .setScale(quoteScale, RoundingMode.CEILING);
                BigDecimal remFee = remQuote.multiply(BigDecimal.valueOf(feeBps))
                        .divide(BPS_DIVISOR, quoteScale, RoundingMode.CEILING);
                requiredRemainingTotal = remQuote.add(remFee);
            }
            BigDecimal maxAllowedQuote = buyOrder.getTotalReservedQuoteAmount().subtract(requiredRemainingTotal);
            if (halfUpQuote.compareTo(maxAllowedQuote) > 0) {
                BigDecimal floorQuote = rawNotional.setScale(quoteScale, RoundingMode.FLOOR);
                return floorQuote.compareTo(BigDecimal.ZERO) > 0 ? floorQuote : null;
            }
        }
        return halfUpQuote;
    }

    private BigDecimal computeCumulativeFeeDelta(
            BigDecimal existingCumulativeQuote,
            BigDecimal existingCumulativeFee,
            BigDecimal newTradeQuote,
            int feeBps,
            int quoteScale
    ) {
        BigDecimal updatedCumulativeQuote = existingCumulativeQuote.add(newTradeQuote);
        BigDecimal expectedCumulativeFee = updatedCumulativeQuote
                .multiply(BigDecimal.valueOf(feeBps))
                .divide(BPS_DIVISOR, quoteScale, RoundingMode.HALF_UP);
        BigDecimal delta = expectedCumulativeFee.subtract(existingCumulativeFee);
        if (delta.compareTo(BigDecimal.ZERO) <= 0) {
            return MoneyUtils.ZERO;
        }
        return MoneyUtils.normalizeNonNegative(delta);
    }

    private void cancelMarketRemainder(Asset asset, Order takerOrder, ParticipantLocks locks) {
        OrderStatus prevStatus = takerOrder.getStatus();
        String reason = !asset.isActive()
                ? "Market order cancelled because asset is inactive"
                : (takerOrder.getFilledQuantity().compareTo(BigDecimal.ZERO) > 0
                        ? "Market order remaining quantity cancelled (IOC)"
                        : "Market order cancelled due to insufficient liquidity (IOC)");

        Order.ReservationRelease release = takerOrder.cancelMarketRemainder(reason);
        Order savedOrder = orderRepository.saveAndFlush(takerOrder);
        orderStatusHistoryRepository.saveAndFlush(
                new OrderStatusHistory(savedOrder, prevStatus, OrderStatus.CANCELLED, reason)
        );

        if (savedOrder.getSide() == OrderSide.BUY && release.quoteAmount().compareTo(BigDecimal.ZERO) > 0) {
            Wallet buyerWallet = locks.walletsByUserId().get(savedOrder.getUser().getId());
            walletService.releaseExcessReservationForSettlement(
                    buyerWallet,
                    release.quoteAmount(),
                    "ORDER_IOC_CANCEL",
                    savedOrder.getId().toString(),
                    reason
            );
        } else if (savedOrder.getSide() == OrderSide.SELL && release.assetQuantity().compareTo(BigDecimal.ZERO) > 0) {
            AssetHolding sellerHolding = locks.holdingsByUserId().get(savedOrder.getUser().getId());
            assetHoldingService.releaseReservedForCancel(
                    sellerHolding,
                    release.assetQuantity(),
                    savedOrder.getUser().getId(),
                    "ORDER_IOC_CANCEL",
                    savedOrder.getId().toString(),
                    reason
            );
        }
    }

    private record ParticipantLocks(
            Map<UUID, Wallet> walletsByUserId,
            Map<UUID, AssetHolding> holdingsByUserId
    ) {
    }

    private record FillQuotePlan(
            BigDecimal execQty,
            BigDecimal quoteAmount,
            BigDecimal requestedBuyerFee,
            BigDecimal sellerFee
    ) {
    }
}
