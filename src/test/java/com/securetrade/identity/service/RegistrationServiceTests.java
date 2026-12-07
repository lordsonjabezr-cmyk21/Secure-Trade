package com.securetrade.identity.service;

import com.securetrade.identity.api.RegisterRequest;
import com.securetrade.identity.api.RegisterResponse;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.domain.UserRole;
import com.securetrade.identity.domain.UserStatus;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.wallet.service.WalletService;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RegistrationServiceTests {

    private UserRepository userRepository;
    private PasswordEncoder passwordEncoder;
    private WalletService walletService;
    private RegistrationService registrationService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        walletService = mock(WalletService.class);
        registrationService = new RegistrationService(userRepository, passwordEncoder, walletService);
    }

    @Test
    @DisplayName("Successful registration saves user with normalized email and encoded password")
    void successfulRegistrationSavesUser() {
        when(userRepository.existsByEmailIgnoreCase("bob@example.com")).thenReturn(false);
        when(passwordEncoder.encode("SecureTrade@123")).thenReturn("hashed_secret");

        User savedUser = new User("bob@example.com", "hashed_secret", "Bob Smith");
        when(userRepository.saveAndFlush(any(User.class))).thenReturn(savedUser);

        RegisterRequest request = new RegisterRequest("  BOB@EXAMPLE.COM  ", "SecureTrade@123", "  Bob Smith  ");
        RegisterResponse response = registrationService.register(request);

        assertNotNull(response);
        assertEquals("bob@example.com", response.email());
        assertEquals("Bob Smith", response.fullName());
        assertEquals(UserRole.USER.name(), response.role());
        assertEquals(UserStatus.ACTIVE.name(), response.status());

        verify(userRepository).saveAndFlush(any(User.class));
        verify(walletService).provisionDefaultWallet(savedUser);
    }

    @Test
    @DisplayName("Pre-check existing email throws EmailAlreadyRegisteredException")
    void preCheckDuplicateEmailThrowsException() {
        when(userRepository.existsByEmailIgnoreCase("existing@example.com")).thenReturn(true);

        RegisterRequest request = new RegisterRequest("existing@example.com", "SecureTrade@123", "Existing User");

        assertThrows(EmailAlreadyRegisteredException.class, () -> registrationService.register(request));
        verify(userRepository, never()).saveAndFlush(any());
        verifyNoInteractions(walletService);
    }

    @Test
    @DisplayName("Database unique email constraint violation is translated to EmailAlreadyRegisteredException")
    void databaseEmailUniqueViolationTranslatesToEmailAlreadyRegisteredException() {
        when(userRepository.existsByEmailIgnoreCase("race@example.com")).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("hashed_secret");

        SQLException sqlException = new SQLException("duplicate key value violates unique constraint \"uq_app_users_email_lower\"", "23505");
        ConstraintViolationException cve = new ConstraintViolationException("duplicate key", sqlException, "uq_app_users_email_lower");
        DataIntegrityViolationException dive = new DataIntegrityViolationException("could not execute statement", cve);

        when(userRepository.saveAndFlush(any(User.class))).thenThrow(dive);

        RegisterRequest request = new RegisterRequest("race@example.com", "SecureTrade@123", "Race User");

        assertThrows(EmailAlreadyRegisteredException.class, () -> registrationService.register(request));
    }

    @Test
    @DisplayName("Non-email database constraint violation is NOT translated to EmailAlreadyRegisteredException")
    void otherDatabaseConstraintViolationIsNotTranslatedToDuplicateEmail() {
        when(userRepository.existsByEmailIgnoreCase("valid@example.com")).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("hashed_secret");

        SQLException sqlException = new SQLException("check constraint violation", "23514");
        ConstraintViolationException cve = new ConstraintViolationException("check constraint", sqlException, "chk_app_users_role");
        DataIntegrityViolationException dive = new DataIntegrityViolationException("could not execute statement", cve);

        when(userRepository.saveAndFlush(any(User.class))).thenThrow(dive);

        RegisterRequest request = new RegisterRequest("valid@example.com", "SecureTrade@123", "Valid User");

        DataIntegrityViolationException thrown = assertThrows(
                DataIntegrityViolationException.class,
                () -> registrationService.register(request)
        );
        assertSame(dive, thrown);
    }
}
