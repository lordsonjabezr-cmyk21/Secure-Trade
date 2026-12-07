package com.securetrade.security;

import com.securetrade.config.JwtProperties;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.domain.UserRole;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtServiceTests {

    private static final UUID TEST_USER_ID =
            UUID.fromString("123e4567-e89b-12d3-a456-426614174000");

    private JwtService jwtService;
    private String secret;
    private SecretKey signingKey;

    @BeforeEach
    void setUp() {
        byte[] keyBytes = new byte[32];
        for (int i = 0; i < keyBytes.length; i++) {
            keyBytes[i] = (byte) (i + 1);
        }

        secret = Base64.getEncoder().encodeToString(keyBytes);
        signingKey = Keys.hmacShaKeyFor(keyBytes);

        JwtProperties properties = new JwtProperties(
                secret,
                900000
        );

        jwtService = new JwtService(properties);
    }

    private User createTestUser() {
        User user = mock(User.class);
        when(user.getId()).thenReturn(TEST_USER_ID);
        when(user.getRole()).thenReturn(UserRole.USER);
        return user;
    }

    @Test
    @DisplayName("Valid secret produces valid verifiable token with correct claims")
    void shouldGenerateValidToken() {
        User user = createTestUser();

        String token = jwtService.generateToken(user);

        assertNotNull(token);
        assertTrue(jwtService.isTokenValid(token));
        assertEquals(TEST_USER_ID, jwtService.extractUserId(token));
        assertEquals("USER", jwtService.extractRole(token));
        assertNotNull(jwtService.extractTokenId(token));
        assertFalse(jwtService.extractTokenId(token).isBlank());
    }

    @Test
    @DisplayName("Reject expired token")
    void shouldRejectExpiredToken() {
        String expiredToken = Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .issuedAt(new Date(System.currentTimeMillis() - 120000))
                .expiration(new Date(System.currentTimeMillis() - 60000))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();

        assertFalse(jwtService.isTokenValid(expiredToken));
    }

    @Test
    @DisplayName("Reject token signed with different secret key")
    void shouldRejectTokenSignedWithDifferentSecret() {
        byte[] differentKeyBytes = new byte[32];
        for (int i = 0; i < differentKeyBytes.length; i++) {
            differentKeyBytes[i] = (byte) (i + 2);
        }

        SecretKey differentKey = Keys.hmacShaKeyFor(differentKeyBytes);

        String forgedToken = Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 900000))
                .signWith(differentKey, Jwts.SIG.HS256)
                .compact();

        assertFalse(jwtService.isTokenValid(forgedToken));
    }

    @Test
    @DisplayName("Reject malformed token string")
    void shouldRejectMalformedToken() {
        assertFalse(jwtService.isTokenValid("this-is-not-a-jwt"));
    }

    @Test
    @DisplayName("Reject null or blank token")
    void shouldRejectNullOrBlankToken() {
        assertFalse(jwtService.isTokenValid(null));
        assertFalse(jwtService.isTokenValid(""));
        assertFalse(jwtService.isTokenValid("   "));
    }

    @Test
    @DisplayName("Reject weak secret with fewer than 256 bits")
    void shouldRejectWeakSecret() {
        JwtProperties weakProperties = new JwtProperties(
                Base64.getEncoder().encodeToString(new byte[16]),
                900000
        );

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> new JwtService(weakProperties)
        );
        assertTrue(ex.getMessage().contains("256 bits"));
    }

    @Test
    @DisplayName("Reject missing or blank secret")
    void shouldRejectMissingOrBlankSecret() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new JwtService(null)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new JwtService(new JwtProperties(null, 900000))
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new JwtService(new JwtProperties("   ", 900000))
        );
    }

    @Test
    @DisplayName("Reject non-Base64 encoded secret string")
    void shouldRejectInvalidBase64Secret() {
        JwtProperties invalidBase64 = new JwtProperties("not_valid_base64!@#$%", 900000);

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> new JwtService(invalidBase64)
        );
        assertTrue(ex.getMessage().contains("Base64"));
    }

    @Test
    @DisplayName("Reject token signed with unexpected algorithm (e.g. HS512)")
    void shouldRejectTokenWithUnexpectedAlgorithm() {
        // Create 64-byte key for HS512
        byte[] keyBytes512 = new byte[64];
        for (int i = 0; i < keyBytes512.length; i++) {
            keyBytes512[i] = (byte) (i + 1);
        }
        SecretKey key512 = Keys.hmacShaKeyFor(keyBytes512);
        JwtProperties props512 = new JwtProperties(
                Base64.getEncoder().encodeToString(keyBytes512),
                900000
        );
        JwtService service512 = new JwtService(props512);

        // Sign a token using HS512
        String hs512Token = Jwts.builder()
                .subject(TEST_USER_ID.toString())
                .claim("role", "USER")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 900000))
                .signWith(key512, Jwts.SIG.HS512)
                .compact();

        // The service expects HS256 explicitly, so HS512 must be rejected
        assertFalse(service512.isTokenValid(hs512Token));
    }

    @Test
    @DisplayName("Reject token without expiration claim")
    void shouldRejectTokenWithoutExpiration() {
        String tokenNoExp = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .issuer(JwtProperties.DEFAULT_ISSUER)
                .subject(TEST_USER_ID.toString())
                .claim("role", "USER")
                .issuedAt(new Date())
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();

        assertFalse(jwtService.isTokenValid(tokenNoExp));
    }

    @Test
    @DisplayName("Reject token with missing or wrong issuer claim")
    void shouldRejectTokenWithInvalidIssuer() {
        String tokenNoIssuer = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(TEST_USER_ID.toString())
                .claim("role", "USER")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 900000))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();

        String tokenWrongIssuer = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .issuer("untrusted-issuer")
                .subject(TEST_USER_ID.toString())
                .claim("role", "USER")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 900000))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();

        assertFalse(jwtService.isTokenValid(tokenNoIssuer));
        assertFalse(jwtService.isTokenValid(tokenWrongIssuer));
    }

    @Test
    @DisplayName("Reject token without jti claim")
    void shouldRejectTokenWithoutJti() {
        String tokenNoJti = Jwts.builder()
                .issuer(JwtProperties.DEFAULT_ISSUER)
                .subject(TEST_USER_ID.toString())
                .claim("role", "USER")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 900000))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();

        assertFalse(jwtService.isTokenValid(tokenNoJti));
    }

    @Test
    @DisplayName("Reject non-positive or excessive JWT expiration configuration")
    void shouldRejectOutOfBoundsExpiration() {
        assertThrows(IllegalArgumentException.class, () ->
                new JwtService(new JwtProperties(secret, 0)));
        assertThrows(IllegalArgumentException.class, () ->
                new JwtService(new JwtProperties(secret, -1000)));
        assertThrows(IllegalArgumentException.class, () ->
                new JwtService(new JwtProperties(secret, JwtProperties.MAX_EXPIRATION_MS + 1)));
    }
}
