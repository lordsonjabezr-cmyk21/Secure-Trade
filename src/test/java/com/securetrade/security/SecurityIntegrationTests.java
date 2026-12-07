package com.securetrade.security;

import com.securetrade.config.JwtProperties;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.domain.UserRole;
import com.securetrade.identity.domain.UserStatus;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.support.AbstractPostgresIntegrationTest;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.crypto.SecretKey;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(SecurityIntegrationTests.TestControllerConfig.class)
class SecurityIntegrationTests extends AbstractPostgresIntegrationTest {

    @TestConfiguration
    static class TestControllerConfig {
        @RestController
        @RequestMapping("/api/test")
        static class ProtectedTestController {

            @GetMapping("/user")
            public ResponseEntity<Map<String, String>> userEndpoint(
                    @AuthenticationPrincipal UserPrincipal principal
            ) {
                return ResponseEntity.ok(Map.of(
                        "userId", principal.getId().toString(),
                        "email", principal.getEmail(),
                        "role", principal.getRole().name()
                ));
            }

            @GetMapping("/admin")
            @PreAuthorize("hasRole('ADMIN')")
            public ResponseEntity<Map<String, String>> adminEndpoint(
                    @AuthenticationPrincipal UserPrincipal principal
            ) {
                return ResponseEntity.ok(Map.of(
                        "userId", principal.getId().toString(),
                        "role", principal.getRole().name(),
                        "message", "admin-access-granted"
                ));
            }
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JwtProperties jwtProperties;

    private SecretKey signingKey;

    @BeforeEach
    void setUp() {
        byte[] keyBytes = Base64.getDecoder().decode(jwtProperties.secret());
        signingKey = Keys.hmacShaKeyFor(keyBytes);
    }

    private User createPersistedUser(String email, UserRole role, UserStatus status) {
        String passwordHash = passwordEncoder.encode("SecureTrade@123");
        User user = new User(email, passwordHash, "Test User");
        user.changeStatus(status);
        user.changeRole(role);
        return userRepository.saveAndFlush(user);
    }

    @Test
    @DisplayName("Public health endpoint without token is accessible")
    void publicHealthEndpointWithoutTokenIsAccessible() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    @DisplayName("Public registration endpoint without token is accessible")
    void registrationEndpointWithoutTokenIsAccessible() throws Exception {
        String request = """
                {
                    "email": "newuser@example.com",
                    "password": "SecurePassword@123",
                    "fullName": "New User"
                }
                """;

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("newuser@example.com"));
    }

    @Test
    @DisplayName("Public login endpoint without token is accessible")
    void loginEndpointWithoutTokenIsAccessible() throws Exception {
        String request = """
                {
                    "email": "nonexistent@example.com",
                    "password": "SecureTrade@123"
                }
                """;

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password"));
    }

    @Test
    @DisplayName("Protected endpoint without token returns 401 with ApiErrorResponse")
    void protectedEndpointWithoutTokenReturns401() throws Exception {
        mockMvc.perform(get("/api/test/user"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Authentication failed"))
                .andExpect(jsonPath("$.path").value("/api/test/user"));
    }

    @Test
    @DisplayName("Protected endpoint with valid USER token authenticates successfully")
    void protectedEndpointWithValidUserTokenAuthenticates() throws Exception {
        User user = createPersistedUser("user@example.com", UserRole.USER, UserStatus.ACTIVE);
        String token = jwtService.generateToken(user);

        mockMvc.perform(get("/api/test/user")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(user.getId().toString()))
                .andExpect(jsonPath("$.email").value("user@example.com"))
                .andExpect(jsonPath("$.role").value("USER"));
    }

    @Test
    @DisplayName("Protected endpoint with valid ADMIN token authenticates successfully")
    void protectedEndpointWithValidAdminTokenAuthenticates() throws Exception {
        User admin = createPersistedUser("admin@example.com", UserRole.ADMIN, UserStatus.ACTIVE);
        String token = jwtService.generateToken(admin);

        mockMvc.perform(get("/api/test/user")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(admin.getId().toString()))
                .andExpect(jsonPath("$.email").value("admin@example.com"))
                .andExpect(jsonPath("$.role").value("ADMIN"));

        mockMvc.perform(get("/api/test/admin")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("admin-access-granted"));
    }

    @Test
    @DisplayName("Protected endpoint with malformed token returns 401")
    void protectedEndpointWithMalformedTokenReturns401() throws Exception {
        mockMvc.perform(get("/api/test/user")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not.a.valid.jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Protected endpoint with expired token returns 401")
    void protectedEndpointWithExpiredTokenReturns401() throws Exception {
        User user = createPersistedUser("expired@example.com", UserRole.USER, UserStatus.ACTIVE);

        String expiredToken = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .issuer(JwtProperties.DEFAULT_ISSUER)
                .subject(user.getId().toString())
                .claim("role", user.getRole().name())
                .issuedAt(new Date(System.currentTimeMillis() - 120000))
                .expiration(new Date(System.currentTimeMillis() - 1000))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();

        mockMvc.perform(get("/api/test/user")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Authentication failed"));
    }

    @Test
    @DisplayName("Protected endpoint with invalid signature returns 401")
    void protectedEndpointWithInvalidSignatureReturns401() throws Exception {
        User user = createPersistedUser("forged@example.com", UserRole.USER, UserStatus.ACTIVE);

        byte[] wrongKeyBytes = new byte[32];
        Arrays.fill(wrongKeyBytes, (byte) 99);
        SecretKey wrongKey = Keys.hmacShaKeyFor(wrongKeyBytes);

        String forgedToken = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .issuer(JwtProperties.DEFAULT_ISSUER)
                .subject(user.getId().toString())
                .claim("role", user.getRole().name())
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 900000))
                .signWith(wrongKey, Jwts.SIG.HS256)
                .compact();

        mockMvc.perform(get("/api/test/user")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + forgedToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Suspended user token returns 401")
    void suspendedUserTokenReturns401() throws Exception {
        User suspendedUser = createPersistedUser("suspended@example.com", UserRole.USER, UserStatus.SUSPENDED);
        String token = jwtService.generateToken(suspendedUser);

        mockMvc.perform(get("/api/test/user")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Disabled user token returns 401")
    void disabledUserTokenReturns401() throws Exception {
        User disabledUser = createPersistedUser("disabled@example.com", UserRole.USER, UserStatus.DISABLED);
        String token = jwtService.generateToken(disabledUser);

        mockMvc.perform(get("/api/test/user")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Authenticated USER attempting ADMIN-only access returns 403")
    void authenticatedUserAttemptingAdminAccessReturns403() throws Exception {
        User user = createPersistedUser("regular@example.com", UserRole.USER, UserStatus.ACTIVE);
        String token = jwtService.generateToken(user);

        mockMvc.perform(get("/api/test/admin")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Token claim role=ADMIN cannot override database role=USER")
    void tokenClaimCannotOverrideDatabaseRole() throws Exception {
        // User in database has USER role
        User user = createPersistedUser("forgedrole@example.com", UserRole.USER, UserStatus.ACTIVE);

        // JWT token forged with ADMIN role claim
        String tokenWithAdminClaim = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .issuer(JwtProperties.DEFAULT_ISSUER)
                .subject(user.getId().toString())
                .claim("role", "ADMIN")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 900000))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();

        // Attempt to access ADMIN-only endpoint
        mockMvc.perform(get("/api/test/admin")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenWithAdminClaim))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Unknown endpoint preserves existing security behavior (401)")
    void unknownEndpointReturns401() throws Exception {
        mockMvc.perform(get("/unknown"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("HTTP security headers are properly configured on responses")
    void httpSecurityHeadersAreProperlyConfigured() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-cache")));
    }

    @Test
    @DisplayName("Unapproved origins do not receive Access-Control-Allow-Origin on public or protected endpoints")
    void unapprovedOriginsDoNotReceiveAllowOriginHeader() throws Exception {
        mockMvc.perform(get("/actuator/health")
                        .header("Origin", "https://unapproved.example.com"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        mockMvc.perform(get("/api/test/user")
                        .header("Origin", "https://unapproved.example.com"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    @DisplayName("Unapproved preflight requests are not granted cross-origin access")
    void unapprovedPreflightRequestIsNotGrantedAccess() throws Exception {
        mockMvc.perform(options("/api/test/user")
                        .header("Origin", "https://unapproved.example.com")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Methods"));
    }

    @Test
    @DisplayName("No wildcard origin is combined with credentials")
    void noWildcardOriginCombinedWithCredentials() throws Exception {
        mockMvc.perform(get("/actuator/health")
                        .header("Origin", "https://attacker.example.com"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
    }

    @Test
    @DisplayName("Existing protected API authorization remains intact with cross-origin Origin header present")
    void protectedApiAuthorizationRemainsIntactUnderCrossOriginRequests() throws Exception {
        User user = createPersistedUser("cors-auth@example.com", UserRole.USER, UserStatus.ACTIVE);
        String token = jwtService.generateToken(user);

        mockMvc.perform(get("/api/test/user")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Origin", "https://unapproved.example.com"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(user.getId().toString()))
                .andExpect(jsonPath("$.email").value("cors-auth@example.com"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
    }
}
