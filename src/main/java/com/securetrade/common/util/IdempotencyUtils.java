package com.securetrade.common.util;

public final class IdempotencyUtils {

    public static final int MAX_KEY_LENGTH = 100;

    private IdempotencyUtils() {
    }

    public static String resolveKey(String headerKey, String bodyKey) {
        String normalizedHeader = (headerKey == null || headerKey.isBlank()) ? null : headerKey.trim();
        String normalizedBody = (bodyKey == null || bodyKey.isBlank()) ? null : bodyKey.trim();

        if (normalizedHeader != null && normalizedBody != null && !normalizedHeader.equals(normalizedBody)) {
            throw new IllegalArgumentException("Idempotency key mismatch between header and request body");
        }

        String resolved = normalizedBody != null ? normalizedBody : normalizedHeader;
        return requireKey(resolved);
    }

    public static String requireKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency key is required");
        }
        String trimmed = idempotencyKey.trim();
        if (trimmed.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("Idempotency key must not exceed " + MAX_KEY_LENGTH + " characters");
        }
        return trimmed;
    }
}
