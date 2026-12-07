package com.securetrade.identity.service;

import com.securetrade.identity.api.RegisterRequest;
import com.securetrade.identity.api.RegisterResponse;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.wallet.service.WalletService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

@Service
public class RegistrationService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final WalletService walletService;

    public RegistrationService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            WalletService walletService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.walletService = walletService;
    }

    @Transactional
    public RegisterResponse register(RegisterRequest request) {

        String email = request.email()
                .trim()
                .toLowerCase(Locale.ROOT);

        String fullName = request.fullName().trim();

        int passwordBytes = request.password()
                .getBytes(StandardCharsets.UTF_8).length;

        if (passwordBytes > 72) {
            throw new IllegalArgumentException(
                    "Password exceeds the maximum supported length"
            );
        }

        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new EmailAlreadyRegisteredException();
        }

        String passwordHash = passwordEncoder.encode(request.password());

        User user = new User(email, passwordHash, fullName);

        try {
            User savedUser = userRepository.saveAndFlush(user);
            walletService.provisionDefaultWallet(savedUser);

            return new RegisterResponse(
                    savedUser.getId(),
                    savedUser.getEmail(),
                    savedUser.getFullName(),
                    savedUser.getRole().name(),
                    savedUser.getStatus().name()
            );

        } catch (DataIntegrityViolationException exception) {
            if (isEmailUniquenessViolation(exception)) {
                throw new EmailAlreadyRegisteredException();
            }
            throw exception;
        }
    }

    private boolean isEmailUniquenessViolation(DataIntegrityViolationException exception) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof org.hibernate.exception.ConstraintViolationException cve) {
                String constraint = cve.getConstraintName();
                if (constraint != null && constraint.toLowerCase(Locale.ROOT).contains("uq_app_users_email_lower")) {
                    return true;
                }
                if ("23505".equals(cve.getSQLState())) {
                    String msg = cve.getMessage();
                    if (msg != null && (msg.toLowerCase(Locale.ROOT).contains("uq_app_users_email_lower")
                            || msg.toLowerCase(Locale.ROOT).contains("email"))) {
                        return true;
                    }
                }
            }
            if (current instanceof java.sql.SQLException sqlEx) {
                if ("23505".equals(sqlEx.getSQLState())) {
                    String msg = sqlEx.getMessage();
                    if (msg != null && (msg.toLowerCase(Locale.ROOT).contains("uq_app_users_email_lower")
                            || msg.toLowerCase(Locale.ROOT).contains("email"))) {
                        return true;
                    }
                }
            }
            String message = current.getMessage();
            if (message != null) {
                String lowerMsg = message.toLowerCase(Locale.ROOT);
                if (lowerMsg.contains("uq_app_users_email_lower")) {
                    return true;
                }
                if (lowerMsg.contains("23505") && lowerMsg.contains("email")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }
}