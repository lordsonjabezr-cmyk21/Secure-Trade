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
}
