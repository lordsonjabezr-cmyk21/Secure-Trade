
package com.securetrade.identity.api;

import java.util.UUID;

public record RegisterResponse(
        UUID id,
        String email,
        String fullName,
        String role,
        String status
) {
}
