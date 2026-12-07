package com.securetrade.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "securetrade.jwt")
public record JwtProperties(
        @NotBlank
        String secret,

        @Positive
        @Max(MAX_EXPIRATION_MS)
        long expirationMs,

        String issuer
) {
    public static final long MAX_EXPIRATION_MS = 3_600_000L;
    public static final String DEFAULT_ISSUER = "securetrade";

    @ConstructorBinding
    public JwtProperties {
        if (issuer == null || issuer.isBlank()) {
            issuer = DEFAULT_ISSUER;
        }
    }

    public JwtProperties(String secret, long expirationMs) {
        this(secret, expirationMs, DEFAULT_ISSUER);
    }
}
