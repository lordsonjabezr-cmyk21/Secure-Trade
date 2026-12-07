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
import java.util.Optional;

@Service
public class AuthenticationService {

    private static final String TOKEN_TYPE = "Bearer";

    /**
     * Precomputed BCrypt cost-12 hash used when an email is not found so login
     * verification performs constant-work password hashing and prevents timing-based
     * account enumeration.
     */
    static final String DUMMY_BCRYPT_HASH =
            "$2a$12$R9h/cIPz0gi.URNNX3kh2OPST9/PgBkqquzi.Ss7KIUgO2t0jWMUW";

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

        Optional<User> userOptional = userRepository.findByEmailIgnoreCase(email);
        String targetHash = userOptional
                .map(User::getPasswordHash)
                .orElse(DUMMY_BCRYPT_HASH);

        boolean passwordMatches = passwordEncoder.matches(
                request.password(),
                targetHash
        );

        if (userOptional.isEmpty()
                || !passwordMatches
                || userOptional.get().getStatus() != UserStatus.ACTIVE) {
            throw new InvalidCredentialsException();
        }

        User user = userOptional.get();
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
