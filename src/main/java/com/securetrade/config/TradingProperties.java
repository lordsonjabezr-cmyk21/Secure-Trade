package com.securetrade.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "securetrade.trading")
public record TradingProperties(
        @Min(0)
        @Max(MAX_FEE_BPS)
        int feeBps
) {
    public static final int DEFAULT_FEE_BPS = 10;
    public static final int MAX_FEE_BPS = 1000;

    public TradingProperties {
        if (feeBps < 0 || feeBps > MAX_FEE_BPS) {
            throw new IllegalArgumentException("Trading fee bps must be between 0 and " + MAX_FEE_BPS);
        }
    }
}
