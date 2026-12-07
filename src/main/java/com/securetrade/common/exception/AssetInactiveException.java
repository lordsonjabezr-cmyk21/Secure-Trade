package com.securetrade.common.exception;

public class AssetInactiveException extends RuntimeException {

    public AssetInactiveException() {
        super("Asset is inactive and cannot be used for trading");
    }
}
