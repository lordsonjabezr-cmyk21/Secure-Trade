package com.securetrade.common.exception;

public class TradeNotFoundException extends RuntimeException {

    public TradeNotFoundException() {
        super("Trade not found");
    }
}
