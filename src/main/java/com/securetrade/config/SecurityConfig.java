package com.securetrade.config;

import com.securetrade.identity.repository.UserRepository;
import com.securetrade.security.JwtAuthenticationFilter;
import com.securetrade.security.JwtService;
import com.securetrade.security.SecurityErrorResponseWriter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final SecurityErrorResponseWriter errorResponseWriter;

    public SecurityConfig(
            JwtService jwtService,
            UserRepository userRepository,
            ObjectMapper objectMapper
    ) {
        this.errorResponseWriter = new SecurityErrorResponseWriter(objectMapper);
        this.jwtAuthenticationFilter = new JwtAuthenticationFilter(
                jwtService,
                userRepository,
                this.errorResponseWriter
        );
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http)
            throws Exception {

        http
            .csrf(csrf -> csrf.disable())
            .formLogin(form -> form.disable())
            .httpBasic(basic -> basic.disable())
            .sessionManagement(session -> session
                .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
            )
            .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint(
                    (request, response, authException) ->
                        errorResponseWriter.writeError(
                            request,
                            response,
                            HttpStatus.UNAUTHORIZED,
                            "Authentication failed"
                        )
                )
                .accessDeniedHandler(
                    (request, response, accessDeniedException) ->
                        errorResponseWriter.writeError(
                            request,
                            response,
                            HttpStatus.FORBIDDEN,
                            "Access denied"
                        )
                )
            )
            .headers(headers -> headers
                .contentTypeOptions(contentType -> {})
                .frameOptions(frame -> frame.deny())
                .referrerPolicy(referrer -> referrer
                    .policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN)
                )
                .cacheControl(cache -> {})
            )
            .authorizeHttpRequests(auth -> auth
                // Public health-check endpoint
                .requestMatchers(
                    HttpMethod.GET,
                    "/actuator/health",
                    "/actuator/health/**"
                ).permitAll()

                // Public authentication endpoints
                .requestMatchers(
                    "/api/v1/auth/**"
                ).permitAll()

                // Admin-only endpoints (defense-in-depth alongside @PreAuthorize)
                .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")

                // All other API endpoints require authentication
                .requestMatchers("/api/**").authenticated()

                // Deny all other requests by default
                .anyRequest().denyAll()
            )
            .addFilterBefore(
                jwtAuthenticationFilter,
                UsernamePasswordAuthenticationFilter.class
            );

        return http.build();
    }

    @Bean
    public UserDetailsService userDetailsService() {
        return username -> {
            throw new UsernameNotFoundException("Stateless JWT authentication only");
        };
    }
}
