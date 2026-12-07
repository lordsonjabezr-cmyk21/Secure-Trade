package com.securetrade.common.exception;

public class DuplicateAssetException extends RuntimeException {

    public DuplicateAssetException() {
        super("An asset with this symbol already exists");
    }
}
