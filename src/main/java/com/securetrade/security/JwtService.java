package com.securetrade.security;

import com.securetrade.config.JwtProperties;
import com.securetrade.identity.domain.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

@Service
public class JwtService {

    private final JwtProperties jwtProperties;
    private final SecretKey signingKey;
    private final String issuer;

    public JwtService(JwtProperties jwtProperties) {
        if (jwtProperties == null || jwtProperties.secret() == null || jwtProperties.secret().isBlank()) {
            throw new IllegalArgumentException(
                    "JWT secret must not be blank"
            );
        }

        if (jwtProperties.expirationMs() <= 0 || jwtProperties.expirationMs() > JwtProperties.MAX_EXPIRATION_MS) {
            throw new IllegalArgumentException(
                    "JWT expiration must be between 1 and " + JwtProperties.MAX_EXPIRATION_MS + " ms"
            );
        }

        this.jwtProperties = jwtProperties;
        this.issuer = (jwtProperties.issuer() == null || jwtProperties.issuer().isBlank())
                ? JwtProperties.DEFAULT_ISSUER
                : jwtProperties.issuer().trim();

        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(jwtProperties.secret());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "JWT secret must be a valid Base64-encoded string"
            );
        }

        if (keyBytes.length < 32) {
            throw new IllegalArgumentException(
                    "JWT secret must contain at least 256 bits"
            );
        }

        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
    }

    public String generateToken(User user) {
        Date issuedAt = new Date();
        Date expiration = new Date(
                issuedAt.getTime() + jwtProperties.expirationMs()
        );

        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .issuer(issuer)
                .subject(user.getId().toString())
                .claim("role", user.getRole().name())
                .issuedAt(issuedAt)
                .expiration(expiration)
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();
    }

    public UUID extractUserId(String token) {
        Claims claims = parseClaims(token);
        return UUID.fromString(claims.getSubject());
    }

    public String extractRole(String token) {
        return parseClaims(token).get("role", String.class);
    }

    public String extractTokenId(String token) {
        return parseClaims(token).getId();
    }

    public boolean isTokenValid(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        try {
            parseClaims(token);
            return true;
        } catch (Exception exception) {
            return false;
        }
    }

    private Claims parseClaims(String token) {
        if (token == null || token.isBlank()) {
            throw new JwtException("Token cannot be null or empty");
        }

        Jws<Claims> jws = Jwts.parser()
                .verifyWith(signingKey)
                .requireIssuer(issuer)
                .build()
                .parseSignedClaims(token);

        String algorithm = jws.getHeader().getAlgorithm();
        if (!"HS256".equals(algorithm)) {
            throw new JwtException("Unexpected signing algorithm: " + algorithm);
        }

        Claims payload = jws.getPayload();
        if (payload.getExpiration() == null) {
            throw new JwtException("JWT is missing required expiration claim");
        }
        if (payload.getId() == null || payload.getId().isBlank()) {
            throw new JwtException("JWT is missing required jti claim");
        }
        if (payload.getSubject() == null || payload.getSubject().isBlank()) {
            throw new JwtException("JWT is missing required subject claim");
        }

        return payload;
    }
}
