package com.securetrade.identity.api;

import com.securetrade.config.JwtProperties;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.domain.UserRole;
import com.securetrade.identity.domain.UserStatus;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.security.JwtService;
import com.securetrade.security.UserPrincipal;
import com.securetrade.support.AbstractPostgresIntegrationTest;
import io.jsonwebtoken.Claims;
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
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(AuthenticationIntegrationTests.TestControllerConfig.class)
class AuthenticationIntegrationTests extends AbstractPostgresIntegrationTest {

    @TestConfiguration
    static class TestControllerConfig {
        @RestController
        @RequestMapping("/api/test")
        static class ProtectedTestController {
            @GetMapping("/auth-workflow")
            public ResponseEntity<Map<String, String>> authWorkflow(
                    @AuthenticationPrincipal UserPrincipal principal
            ) {
                return ResponseEntity.ok(Map.of(
                        "userId", principal.getId().toString(),
                        "email", principal.getEmail(),
                        "role", principal.getRole().name()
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

    @Autowired
    private ObjectMapper objectMapper;

    private SecretKey signingKey;

    @BeforeEach
    void setUp() {
        byte[] keyBytes = Base64.getDecoder().decode(jwtProperties.secret());
        signingKey = Keys.hmacShaKeyFor(keyBytes);
    }

    private User createUser(String email, UserStatus status) {
        return createUser(email, "SecureTrade@123", UserRole.USER, status);
    }

    private User createUser(String email, UserRole role, UserStatus status) {
        return createUser(email, "SecureTrade@123", role, status);
    }

    private User createUser(String email, String rawPassword, UserRole role, UserStatus status) {
        String passwordHash = passwordEncoder.encode(rawPassword);
        User user = new User(email, passwordHash, "Test User");
        user.changeStatus(status);
        if (role != UserRole.USER) {
            user.changeRole(role);
        }
        return userRepository.saveAndFlush(user);
    }

    @Test
    @DisplayName("1. Successful login returns HTTP 200 with complete response fields and security headers")
    void shouldAuthenticateUserWithValidCredentials() throws Exception {
        User user = createUser("alice@example.com", UserStatus.ACTIVE);

        String request = """
                {
                    "email": "alice@example.com",
                    "password": "SecureTrade@123"
                }
                """;

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-cache")))
                .andExpect(jsonPath("$.userId").value(user.getId().toString()))
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.fullName").value("Test User"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.accessToken").isString())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    @DisplayName("2. JWT signature verifies and claims match user attributes and configuration")
    void shouldIssueValidJwtWithCorrectClaimsAndExpiration() throws Exception {
        User user = createUser("bob@example.com", UserStatus.ACTIVE);

        String request = """
                {
                    "email": "bob@example.com",
                    "password": "SecureTrade@123"
                }
                """;

        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode responseJson = objectMapper.readTree(result.getResponse().getContentAsString());
        String accessToken = responseJson.get("accessToken").asText();

        assertNotNull(accessToken);
        assertFalse(accessToken.isBlank());
        assertTrue(jwtService.isTokenValid(accessToken));

        Claims claims = Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(accessToken)
                .getPayload();

        assertEquals(user.getId().toString(), claims.getSubject());
        assertEquals(JwtProperties.DEFAULT_ISSUER, claims.getIssuer());
        assertNotNull(claims.getId());
        assertFalse(claims.getId().isBlank());
        assertEquals("USER", claims.get("role", String.class));
        assertEquals(user.getId(), jwtService.extractUserId(accessToken));
        assertEquals("USER", jwtService.extractRole(accessToken));

        Date issuedAt = claims.getIssuedAt();
        Date expiration = claims.getExpiration();
        assertNotNull(issuedAt);
        assertNotNull(expiration);

        long diffMs = expiration.getTime() - issuedAt.getTime();
        assertEquals(900000L, diffMs);
        assertTrue(expiration.after(new Date()));
    }

    @Test
    @DisplayName("3. JWT role claim matches ADMIN role at issuance")
    void shouldIssueAdminJwtWithAdminRoleClaim() throws Exception {
        User admin = createUser("admin@example.com", UserRole.ADMIN, UserStatus.ACTIVE);

        String request = """
                {
                    "email": "admin@example.com",
                    "password": "SecureTrade@123"
                }
                """;

        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andReturn();

        JsonNode responseJson = objectMapper.readTree(result.getResponse().getContentAsString());
        String accessToken = responseJson.get("accessToken").asText();

        Claims claims = Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(accessToken)
                .getPayload();

        assertEquals(admin.getId().toString(), claims.getSubject());
        assertEquals("ADMIN", claims.get("role", String.class));
        assertEquals(admin.getId(), jwtService.extractUserId(accessToken));
        assertEquals("ADMIN", jwtService.extractRole(accessToken));
    }

    @Test
    @DisplayName("4. Email matching is case-insensitive")
    void shouldAuthenticateWithCaseInsensitiveEmail() throws Exception {
        createUser("charlie@example.com", UserStatus.ACTIVE);

        String request = """
                {
                    "email": "CHARLIE@EXAMPLE.COM",
                    "password": "SecureTrade@123"
                }
                """;

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("charlie@example.com"))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"));
    }

    @Test
    @DisplayName("5. Authenticates with multibyte Unicode password")
    void shouldAuthenticateWithMultibyteUnicodePassword() throws Exception {
        String unicodePassword = "SecureTrade€123";
        createUser("unicode-login@example.com", unicodePassword, UserRole.USER, UserStatus.ACTIVE);

        LoginRequest request = new LoginRequest("unicode-login@example.com", unicodePassword);

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("unicode-login@example.com"))
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    @DisplayName("6. Authenticates with password at exact 72-byte BCrypt limit")
    void shouldAuthenticateWithExact72BytePassword() throws Exception {
        String exact72Bytes = "B".repeat(72);
        assertEquals(72, exact72Bytes.getBytes(StandardCharsets.UTF_8).length);
        createUser("exact72-login@example.com", exact72Bytes, UserRole.USER, UserStatus.ACTIVE);

        LoginRequest request = new LoginRequest("exact72-login@example.com", exact72Bytes);

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("exact72-login@example.com"))
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    @DisplayName("7. Rejects login password exceeding 72 UTF-8 bytes without silent truncation")
    void shouldRejectPasswordExceeding72BytesWithoutTruncation() throws Exception {
        // Register user with exact 72 UTF-8 bytes (24 Euro symbols, 24 * 3 = 72 bytes)
        String exact72Bytes = "€".repeat(24);
        assertEquals(24, exact72Bytes.length());
        assertEquals(72, exact72Bytes.getBytes(StandardCharsets.UTF_8).length);
        createUser("truncate-test@example.com", exact72Bytes, UserRole.USER, UserStatus.ACTIVE);

        // Attempt login with 25 Euro symbols (25 chars passes @Size(max=72), but 75 UTF-8 bytes > 72 bytes)
        // If BCrypt silently truncated at 72 bytes, it would match the first 24 Euro symbols!
        String exceedingPassword = "€".repeat(25);
        assertEquals(25, exceedingPassword.length());
        assertEquals(75, exceedingPassword.getBytes(StandardCharsets.UTF_8).length);

        LoginRequest request = new LoginRequest("truncate-test@example.com", exceedingPassword);

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Invalid email or password"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @Test
    @DisplayName("8. Incorrect password returns generic 401 without issuing a token")
    void shouldRejectIncorrectPassword() throws Exception {
        createUser("alice@example.com", UserStatus.ACTIVE);

        String request = """
                {
                    "email": "alice@example.com",
                    "password": "WrongPassword@123"
                }
                """;

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Invalid email or password"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @Test
    @DisplayName("9. Unknown email returns generic 401 without issuing a token")
    void shouldRejectUnknownEmail() throws Exception {
        String request = """
                {
                    "email": "unknown@example.com",
                    "password": "SecureTrade@123"
                }
                """;

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Invalid email or password"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @Test
    @DisplayName("10. Suspended account returns generic 401 without issuing a token")
    void shouldRejectSuspendedAccount() throws Exception {
        createUser("suspended@example.com", UserStatus.SUSPENDED);

        String request = """
                {
                    "email": "suspended@example.com",
                    "password": "SecureTrade@123"
                }
                """;

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Invalid email or password"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @Test
    @DisplayName("11. Disabled account returns generic 401 without issuing a token")
    void shouldRejectDisabledAccount() throws Exception {
        createUser("disabled@example.com", UserStatus.DISABLED);

        String request = """
                {
                    "email": "disabled@example.com",
                    "password": "SecureTrade@123"
                }
                """;

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Invalid email or password"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @Test
    @DisplayName("12. End-to-end workflow: register, login, extract token, and access protected endpoint")
    void endToEndRegistrationLoginAndProtectedAccessWorkflow() throws Exception {
        // 1. Register a user through POST /api/v1/auth/register
        RegisterRequest registerRequest = new RegisterRequest(
                "workflow@example.com",
                "SecurePassword@123",
                "Workflow User"
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registerRequest)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("workflow@example.com"))
                .andExpect(jsonPath("$.fullName").value("Workflow User"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // 2. Log in through POST /api/v1/auth/login
        LoginRequest loginRequest = new LoginRequest(
                "workflow@example.com",
                "SecurePassword@123"
        );

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(loginRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn();

        // 3. Extract the returned access token
        JsonNode responseNode = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String accessToken = responseNode.get("accessToken").asText();
        assertNotNull(accessToken);
        assertFalse(accessToken.isBlank());

        // 4. Send a request to a protected endpoint using: Authorization: Bearer <access_token>
        // 5. Verify that Spring Security authenticates the request
        mockMvc.perform(get("/api/test/auth-workflow")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("workflow@example.com"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.userId").isNotEmpty());

        // Also verify request without token is rejected with 401
        mockMvc.perform(get("/api/test/auth-workflow"))
                .andExpect(status().isUnauthorized());
    }
}
