package com.securetrade.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "securetrade.trading")
public record TradingProperties(
        @Min(0)
        @Max(MAX_FEE_BPS)
        int feeBps,

        @Min(100)
        long matchingRecoveryDelayMs,

        @Min(5)
        long matchingStaleSeconds
) {
    public static final int DEFAULT_FEE_BPS = 10;
    public static final int MAX_FEE_BPS = 1000;
    public static final long DEFAULT_RECOVERY_DELAY_MS = 5_000L;
    public static final long DEFAULT_STALE_SECONDS = 30L;

    @ConstructorBinding
    public TradingProperties {
        if (feeBps < 0 || feeBps > MAX_FEE_BPS) {
            throw new IllegalArgumentException("Trading fee bps must be between 0 and " + MAX_FEE_BPS);
        }
        if (matchingRecoveryDelayMs <= 0) {
            matchingRecoveryDelayMs = DEFAULT_RECOVERY_DELAY_MS;
        }
        if (matchingStaleSeconds <= 0) {
            matchingStaleSeconds = DEFAULT_STALE_SECONDS;
        }
    }

    public TradingProperties(int feeBps) {
        this(feeBps, DEFAULT_RECOVERY_DELAY_MS, DEFAULT_STALE_SECONDS);
    }
}
