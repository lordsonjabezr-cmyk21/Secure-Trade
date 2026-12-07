package com.securetrade.identity.service;

import com.securetrade.config.JwtProperties;
import com.securetrade.identity.api.LoginRequest;
import com.securetrade.identity.api.LoginResponse;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.domain.UserRole;
import com.securetrade.identity.domain.UserStatus;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class AuthenticationServiceTests {

    private static final UUID USER_ID = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
    private static final String EMAIL = "alice@example.com";
    private static final String RAW_PASSWORD = "SecureTrade@123";
    private static final String PASSWORD_HASH = "hashed_password";
    private static final String GENERATED_TOKEN = "jwt.access.token";
    private static final long EXPIRATION_MS = 900_000L;

    private UserRepository userRepository;
    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;
    private JwtProperties jwtProperties;
    private AuthenticationService authenticationService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        jwtService = mock(JwtService.class);
        jwtProperties = new JwtProperties("dGhpc2lzYXZlcnlzZWN1cmVqd3RzZWNyZXRrZXkxMjM0NTY3ODk=", EXPIRATION_MS);

        authenticationService = new AuthenticationService(
                userRepository,
                passwordEncoder,
                jwtService,
                jwtProperties
        );
    }

    private User createMockUser(UserRole role, UserStatus status) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(USER_ID);
        when(user.getEmail()).thenReturn(EMAIL);
        when(user.getFullName()).thenReturn("Alice Johnson");
        when(user.getPasswordHash()).thenReturn(PASSWORD_HASH);
        when(user.getRole()).thenReturn(role);
        when(user.getStatus()).thenReturn(status);
        return user;
    }

    @Test
    @DisplayName("Successful authentication returns populated LoginResponse with Bearer token and expiration in seconds")
    void successfulAuthenticationReturnsLoginResponse() {
        User user = createMockUser(UserRole.USER, UserStatus.ACTIVE);
        when(userRepository.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches(RAW_PASSWORD, PASSWORD_HASH)).thenReturn(true);
        when(jwtService.generateToken(user)).thenReturn(GENERATED_TOKEN);

        LoginRequest request = new LoginRequest("  Alice@Example.Com  ", RAW_PASSWORD);
        LoginResponse response = authenticationService.authenticate(request);

        assertNotNull(response);
        assertEquals(USER_ID, response.userId());
        assertEquals(EMAIL, response.email());
        assertEquals("Alice Johnson", response.fullName());
        assertEquals(UserRole.USER, response.role());
        assertEquals(GENERATED_TOKEN, response.accessToken());
        assertEquals("Bearer", response.tokenType());
        assertEquals(900L, response.expiresIn());

        verify(jwtService, times(1)).generateToken(user);
        verify(userRepository, times(1)).findByEmailIgnoreCase(EMAIL);
    }

    @Test
    @DisplayName("Email lookup normalizes email to trimmed lowercase")
    void emailLookupNormalizesInput() {
        User user = createMockUser(UserRole.USER, UserStatus.ACTIVE);
        when(userRepository.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches(RAW_PASSWORD, PASSWORD_HASH)).thenReturn(true);
        when(jwtService.generateToken(user)).thenReturn(GENERATED_TOKEN);

        LoginRequest request = new LoginRequest("  ALICE@EXAMPLE.COM  ", RAW_PASSWORD);
        authenticationService.authenticate(request);

        verify(userRepository).findByEmailIgnoreCase("alice@example.com");
    }

    @Test
    @DisplayName("Unknown email performs dummy BCrypt match and throws InvalidCredentialsException without issuing token")
    void unknownEmailThrowsInvalidCredentialsException() {
        when(userRepository.findByEmailIgnoreCase(anyString())).thenReturn(Optional.empty());
        when(passwordEncoder.matches(RAW_PASSWORD, AuthenticationService.DUMMY_BCRYPT_HASH)).thenReturn(false);

        LoginRequest request = new LoginRequest("unknown@example.com", RAW_PASSWORD);

        assertThrows(InvalidCredentialsException.class, () ->
                authenticationService.authenticate(request));

        verify(passwordEncoder, times(1))
                .matches(RAW_PASSWORD, AuthenticationService.DUMMY_BCRYPT_HASH);
        verify(jwtService, never()).generateToken(any());
    }

    @Test
    @DisplayName("Dummy BCrypt hash executes real BCrypt(12) verification cleanly without matching")
    void dummyBcryptHashWorksWithRealPasswordEncoder() {
        PasswordEncoder realEncoder = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12);
        AuthenticationService realService = new AuthenticationService(
                userRepository,
                realEncoder,
                jwtService,
                jwtProperties
        );
        when(userRepository.findByEmailIgnoreCase("missing@example.com")).thenReturn(Optional.empty());

        LoginRequest request = new LoginRequest("missing@example.com", RAW_PASSWORD);

        assertThrows(InvalidCredentialsException.class, () ->
                realService.authenticate(request));
        verify(jwtService, never()).generateToken(any());
    }

    @Test
    @DisplayName("Incorrect password throws InvalidCredentialsException without generating a token")
    void incorrectPasswordThrowsInvalidCredentialsException() {
        User user = createMockUser(UserRole.USER, UserStatus.ACTIVE);
        when(userRepository.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("WrongPassword", PASSWORD_HASH)).thenReturn(false);

        LoginRequest request = new LoginRequest(EMAIL, "WrongPassword");

        assertThrows(InvalidCredentialsException.class, () ->
                authenticationService.authenticate(request));

        verify(jwtService, never()).generateToken(any());
    }

    @Test
    @DisplayName("Suspended user throws InvalidCredentialsException without generating a token")
    void suspendedUserThrowsInvalidCredentialsException() {
        User user = createMockUser(UserRole.USER, UserStatus.SUSPENDED);
        when(userRepository.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches(RAW_PASSWORD, PASSWORD_HASH)).thenReturn(true);

        LoginRequest request = new LoginRequest(EMAIL, RAW_PASSWORD);

        assertThrows(InvalidCredentialsException.class, () ->
                authenticationService.authenticate(request));

        verify(jwtService, never()).generateToken(any());
    }

    @Test
    @DisplayName("Disabled user throws InvalidCredentialsException without generating a token")
    void disabledUserThrowsInvalidCredentialsException() {
        User user = createMockUser(UserRole.USER, UserStatus.DISABLED);
        when(userRepository.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches(RAW_PASSWORD, PASSWORD_HASH)).thenReturn(true);

        LoginRequest request = new LoginRequest(EMAIL, RAW_PASSWORD);

        assertThrows(InvalidCredentialsException.class, () ->
                authenticationService.authenticate(request));

        verify(jwtService, never()).generateToken(any());
    }

    @Test
    @DisplayName("Password exceeding 72 UTF-8 bytes throws InvalidCredentialsException without passing to BCrypt")
    void passwordExceeding72BytesThrowsInvalidCredentialsException() {
        String longPassword = "A".repeat(73);
        LoginRequest request = new LoginRequest(EMAIL, longPassword);

        assertThrows(InvalidCredentialsException.class, () ->
                authenticationService.authenticate(request));

        verify(jwtService, never()).generateToken(any());
        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    @Test
    @DisplayName("Null request or null credentials throws InvalidCredentialsException")
    void nullInputsThrowInvalidCredentialsException() {
        assertThrows(InvalidCredentialsException.class, () ->
                authenticationService.authenticate(null));
        assertThrows(InvalidCredentialsException.class, () ->
                authenticationService.authenticate(new LoginRequest(null, RAW_PASSWORD)));
        assertThrows(InvalidCredentialsException.class, () ->
                authenticationService.authenticate(new LoginRequest(EMAIL, null)));

        verify(jwtService, never()).generateToken(any());
    }
}
