package com.securetrade.order.domain;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.domain.AssetType;
import com.securetrade.common.exception.InvalidOrderStateException;
import com.securetrade.common.util.MoneyUtils;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.identity.domain.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class OrderTests {

    private User sampleUser() {
        return new User("order@example.com", "hash", "Order User");
    }

    private Asset sampleAsset() {
        return new Asset("AAPL", "Apple Inc.", AssetType.EQUITY, "USD", 4, 2, 4, new BigDecimal("185.00"), true);
    }

    @Test
    @DisplayName("BUY LIMIT lifecycle transitions PENDING -> OPEN -> CANCELLED and releases exact reservation")
    void buyLimitLifecycleAndCancelRelease() {
        Order order = Order.createBuyLimit(
                sampleUser(),
                sampleAsset(),
                new BigDecimal("2.0000"),
                new BigDecimal("100.00"),
                new BigDecimal("200.0000"),
                new BigDecimal("0.2000"),
                "key-1"
        );

        assertEquals(OrderStatus.PENDING, order.getStatus());
        assertEquals(new BigDecimal("200.2000"), order.getTotalReservedQuoteAmount());
        assertTrue(order.isCancellable());

        order.markOpen();
        assertEquals(OrderStatus.OPEN, order.getStatus());

        Order.ReservationRelease release = order.cancel("Changed mind");
        assertEquals(OrderStatus.CANCELLED, order.getStatus());
        assertEquals(new BigDecimal("200.2000"), release.quoteAmount());
        assertEquals(AssetHolding.ZERO, release.assetQuantity());
        assertEquals(MoneyUtils.ZERO, order.getReservedQuoteAmount());
        assertEquals(MoneyUtils.ZERO, order.getReservedFeeAmount());
        assertFalse(order.isCancellable());

        assertThrows(InvalidOrderStateException.class, () -> order.cancel("Retry cancel"));
    }

    @Test
    @DisplayName("BUY MARKET enforces combined reservation does not exceed maxQuoteAmount")
    void buyMarketRejectsCombinedReservationExceedingCap() {
        assertThrows(IllegalStateException.class, () ->
                Order.createBuyMarket(
                        sampleUser(),
                        sampleAsset(),
                        new BigDecimal("1.0000"),
                        new BigDecimal("100.0000"),
                        new BigDecimal("100.0000"),
                        new BigDecimal("0.1000"),
                        "key-bad"
                ));

        Order validMarket = Order.createBuyMarket(
                sampleUser(),
                sampleAsset(),
                new BigDecimal("1.0000"),
                new BigDecimal("100.0000"),
                new BigDecimal("99.9001"),
                new BigDecimal("0.0999"),
                "key-ok"
        );
        assertEquals(new BigDecimal("100.0000"), validMarket.getTotalReservedQuoteAmount());
    }

    @Test
    @DisplayName("BUY LIMIT applyBuyFill updates cumulative amounts, preserves remaining reservation, and releases excess")
    void buyLimitPartialAndFinalFill() {
        Order order = Order.createBuyLimit(
                sampleUser(),
                sampleAsset(),
                new BigDecimal("2.0000"),
                new BigDecimal("100.00"),
                new BigDecimal("200.0000"),
                new BigDecimal("0.2000"),
                "key-buy-fill"
        );
        order.markOpen();

        // Fill 1 share at better maker price 90.00, requested fee = 0.09
        Order.BuyFillAdjustment first = order.applyBuyFill(
                new BigDecimal("1.0000"),
                new BigDecimal("90.0000"),
                new BigDecimal("0.0900"),
                10,
                2
        );
        assertEquals(OrderStatus.PARTIALLY_FILLED, order.getStatus());
        assertEquals(0, new BigDecimal("0.0900").compareTo(first.actualBuyerFee()));
        // Remaining 1 share needs 100.0000 + 0.1000 = 100.1000; budget available was 200.2000 - 100.1000 = 100.1000
        // Spent 90.0900 -> excess released = 10.0100
        assertEquals(0, new BigDecimal("10.0100").compareTo(first.excessQuoteReleased()));
        assertEquals(0, new BigDecimal("100.0000").compareTo(order.getReservedQuoteAmount()));
        assertEquals(0, new BigDecimal("0.1000").compareTo(order.getReservedFeeAmount()));
        assertEquals(0, new BigDecimal("90.0000").compareTo(order.getCumulativeQuoteAmount()));
        assertEquals(0, new BigDecimal("0.0900").compareTo(order.getCumulativeFeeAmount()));

        // Fill remaining 1 share at 95.00, requested fee = 0.0950
        Order.BuyFillAdjustment second = order.applyBuyFill(
                new BigDecimal("1.0000"),
                new BigDecimal("95.0000"),
                new BigDecimal("0.0950"),
                10,
                2
        );
        assertEquals(OrderStatus.FILLED, order.getStatus());
        assertEquals(0, new BigDecimal("0.0950").compareTo(second.actualBuyerFee()));
        assertEquals(0, new BigDecimal("5.0050").compareTo(second.excessQuoteReleased()));
        assertEquals(0, BigDecimal.ZERO.compareTo(order.getTotalReservedQuoteAmount()));
        assertEquals(0, new BigDecimal("185.0000").compareTo(order.getCumulativeQuoteAmount()));
        assertEquals(0, new BigDecimal("0.1850").compareTo(order.getCumulativeFeeAmount()));
    }

    @Test
    @DisplayName("BUY MARKET caps buyer fee to remaining budget on final micro-fill and SELL updates reserved asset")
    void buyMarketFeeCapAndSellFill() {
        Order buyMarket = Order.createBuyMarket(
                sampleUser(),
                sampleAsset(),
                new BigDecimal("2.0000"),
                new BigDecimal("100.0000"),
                new BigDecimal("99.9001"),
                new BigDecimal("0.0999"),
                "key-mkt-cap"
        );
        buyMarket.markOpen();

        // Fill exhausts principal cleanly leaving only 0.0500 budget while requested fee is 0.0999
        Order.BuyFillAdjustment adj = buyMarket.applyBuyFill(
                new BigDecimal("2.0000"),
                new BigDecimal("99.9500"),
                new BigDecimal("0.0999"),
                10,
                2
        );
        assertEquals(OrderStatus.FILLED, buyMarket.getStatus());
        assertEquals(0, new BigDecimal("0.0500").compareTo(adj.actualBuyerFee()));
        assertEquals(0, BigDecimal.ZERO.compareTo(adj.excessQuoteReleased()));
        assertEquals(0, new BigDecimal("100.0000").compareTo(
                buyMarket.getCumulativeQuoteAmount().add(buyMarket.getCumulativeFeeAmount())));

        Order sellLimit = Order.createSell(
                sampleUser(),
                sampleAsset(),
                OrderType.LIMIT,
                new BigDecimal("2.0000"),
                new BigDecimal("100.00"),
                "key-sell-fill"
        );
        sellLimit.markOpen();
        sellLimit.applySellFill(new BigDecimal("0.5000"), new BigDecimal("50.0000"), new BigDecimal("0.0500"));
        assertEquals(OrderStatus.PARTIALLY_FILLED, sellLimit.getStatus());
        assertEquals(0, new BigDecimal("1.50000000").compareTo(sellLimit.getReservedAssetQuantity()));
        assertEquals(0, new BigDecimal("50.0000").compareTo(sellLimit.getCumulativeQuoteAmount()));
        assertEquals(0, new BigDecimal("0.0500").compareTo(sellLimit.getCumulativeFeeAmount()));

        assertThrows(InvalidOrderStateException.class, () -> sellLimit.cancelMarketRemainder("not market"));
    }
}
