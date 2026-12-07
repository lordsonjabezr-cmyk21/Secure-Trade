package com.securetrade.identity.service;

import com.securetrade.config.JwtProperties;
import com.securetrade.identity.api.LoginRequest;
import com.securetrade.identity.api.LoginResponse;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.domain.UserStatus;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.security.JwtService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

@Service
public class AuthenticationService {

    private static final String TOKEN_TYPE = "Bearer";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final JwtProperties jwtProperties;

    public AuthenticationService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            JwtProperties jwtProperties) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.jwtProperties = jwtProperties;
    }

    @Transactional(readOnly = true)
    public LoginResponse authenticate(LoginRequest request) {

        if (request == null || request.email() == null || request.password() == null) {
            throw new InvalidCredentialsException();
        }

        int passwordBytes = request.password()
                .getBytes(StandardCharsets.UTF_8).length;
        if (passwordBytes > 72) {
            throw new InvalidCredentialsException();
        }

        String email = request.email()
                .trim()
                .toLowerCase(Locale.ROOT);

        User user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(InvalidCredentialsException::new);

        if (!passwordEncoder.matches(
                request.password(),
                user.getPasswordHash())) {
            throw new InvalidCredentialsException();
        }

        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new InvalidCredentialsException();
        }

        String accessToken = jwtService.generateToken(user);
        long expiresIn = jwtProperties.expirationMs() / 1000;

        return new LoginResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                accessToken,
                TOKEN_TYPE,
                expiresIn
        );
    }
}
