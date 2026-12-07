package com.securetrade.identity.api;

import com.securetrade.identity.domain.UserRole;

import java.util.UUID;

public record LoginResponse(
        UUID userId,
        String email,
        String fullName,
        UserRole role,
        String accessToken,
        String tokenType,
        long expiresIn
) {
}
