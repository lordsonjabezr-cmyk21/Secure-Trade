package com.securetrade.identity.api;

import com.securetrade.identity.domain.User;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class RegistrationIntegrationTests extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("Successfully registers user with valid credentials, hashes password, and returns no credentials")
    void shouldRegisterUserSuccessfully() throws Exception {
        String password = "SecureTrade@123";

        RegisterRequest request = new RegisterRequest(
                "alice@example.com",
                password,
                "Alice Johnson"
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.fullName").value("Alice Johnson"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        User savedUser = userRepository
                .findByEmailIgnoreCase("alice@example.com")
                .orElseThrow();

        assertNotEquals(password, savedUser.getPasswordHash());
        assertTrue(passwordEncoder.matches(password, savedUser.getPasswordHash()));
    }

    @Test
    @DisplayName("Accepts password at minimum allowed length (12 characters)")
    void shouldAcceptMinimumAllowedPasswordLength() throws Exception {
        String minPassword = "P@ssword1234"; // exactly 12 characters
        assertEquals(12, minPassword.length());

        RegisterRequest request = new RegisterRequest(
                "minpass@example.com",
                minPassword,
                "Min Password User"
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("minpass@example.com"));
    }

    @Test
    @DisplayName("Rejects password below minimum length (11 characters)")
    void shouldRejectPasswordShorterThanMinimumLength() throws Exception {
        String shortPassword = "P@ssword123"; // 11 characters
        assertEquals(11, shortPassword.length());

        RegisterRequest request = new RegisterRequest(
                "short@example.com",
                shortPassword,
                "Short Pass User"
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Request validation failed"));
    }

    @Test
    @DisplayName("Accepts password at exact 72-byte BCrypt limit")
    void shouldAcceptPasswordAtExactBcryptByteLimit() throws Exception {
        String exact72Bytes = "A".repeat(72);
        assertEquals(72, exact72Bytes.getBytes(StandardCharsets.UTF_8).length);

        RegisterRequest request = new RegisterRequest(
                "exact72@example.com",
                exact72Bytes,
                "Exact 72 User"
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("exact72@example.com"));

        User saved = userRepository.findByEmailIgnoreCase("exact72@example.com").orElseThrow();
        assertTrue(passwordEncoder.matches(exact72Bytes, saved.getPasswordHash()));
    }

    @Test
    @DisplayName("Rejects password exceeding 72-byte limit (ASCII 73 chars)")
    void shouldRejectPasswordExceedingBcryptByteLimit() throws Exception {
        String longPassword = "A".repeat(73);

        RegisterRequest request = new RegisterRequest(
                "long@example.com",
                longPassword,
                "Long Password User"
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Accepts multibyte Unicode password within 72 bytes")
    void shouldAcceptMultibyteUnicodePasswordWithinLimit() throws Exception {
        // "SecureTrade€123" -> 15 chars, € is 3 bytes in UTF-8 -> 17 bytes total
        String unicodePassword = "SecureTrade€123";
        int byteLen = unicodePassword.getBytes(StandardCharsets.UTF_8).length;
        assertTrue(byteLen > 12 && byteLen <= 72);

        RegisterRequest request = new RegisterRequest(
                "unicode@example.com",
                unicodePassword,
                "Unicode User"
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("unicode@example.com"));

        User saved = userRepository.findByEmailIgnoreCase("unicode@example.com").orElseThrow();
        assertTrue(passwordEncoder.matches(unicodePassword, saved.getPasswordHash()));
    }

    @Test
    @DisplayName("Rejects multibyte Unicode password exceeding 72 bytes even if character count <= 72")
    void shouldRejectMultibyteUnicodePasswordExceeding72Bytes() throws Exception {
        // 25 euro symbols (€) is 25 chars (<= 72 char limit) but 25 * 3 = 75 UTF-8 bytes (> 72)
        String unicodePassword = "€".repeat(25);
        assertEquals(25, unicodePassword.length());
        assertEquals(75, unicodePassword.getBytes(StandardCharsets.UTF_8).length);

        RegisterRequest request = new RegisterRequest(
                "unicodelarge@example.com",
                unicodePassword,
                "Unicode Large User"
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid request data"));
    }

    @Test
    @DisplayName("Rejects duplicate email ignoring case and returns controlled 409 without leaking SQL details")
    void shouldRejectDuplicateEmailIgnoringCase() throws Exception {
        RegisterRequest firstRequest = new RegisterRequest(
                "alice@example.com",
                "SecureTrade@123",
                "Alice Johnson"
        );

        RegisterRequest duplicateRequest = new RegisterRequest(
                "ALICE@example.com",
                "AnotherSecure@123",
                "Alice Smith"
        );

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(firstRequest)))
                .andExpect(status().isCreated());

        var result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(duplicateRequest)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("An account with this email already exists"))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertFalse(body.contains("app_users"));
        assertFalse(body.contains("uq_app_users_email_lower"));
        assertFalse(body.contains("SQL"));
        assertFalse(body.contains("DataIntegrityViolationException"));
    }

    @Test
    @DisplayName("Rejects invalid email format")
    void shouldRejectInvalidEmail() throws Exception {
        String request = """
                {
                    "email": "invalid-email",
                    "password": "SecureTrade@123",
                    "fullName": "Alice Johnson"
                }
                """;

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isBadRequest());
    }
}
