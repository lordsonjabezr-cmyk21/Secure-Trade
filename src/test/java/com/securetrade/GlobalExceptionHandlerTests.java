package com.securetrade;

import com.securetrade.exception.GlobalExceptionHandler;
import com.securetrade.identity.service.EmailAlreadyRegisteredException;
import com.securetrade.identity.service.InvalidCredentialsException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.MethodArgumentNotValidException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class GlobalExceptionHandlerTests {

    private GlobalExceptionHandler handler;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        handler = new GlobalExceptionHandler();

        request = new MockHttpServletRequest();
        request.setRequestURI("/api/v1/orders");
    }

    @Test
    @DisplayName("General exception returns 500 without leaking details")
    void shouldReturnInternalServerErrorWithoutLeakingDetails() {
        Exception exception = new RuntimeException(
                "Database password is secret"
        );

        var response = handler.handleGeneralException(exception, request);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(500, response.getBody().status());
        assertEquals(
                "An unexpected error occurred",
                response.getBody().message()
        );
        assertEquals("/api/v1/orders", response.getBody().path());
        assertTrue(
                !response.getBody().message().contains("Database password")
        );
    }

    @Test
    @DisplayName("Validation exception returns 400 Bad Request")
    void shouldReturnBadRequestForValidationErrors() {
        MethodArgumentNotValidException exception =
                mock(MethodArgumentNotValidException.class);

        var response = handler.handleValidationException(exception, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(400, response.getBody().status());
        assertEquals(
                "Request validation failed",
                response.getBody().message()
        );
    }

    @Test
    @DisplayName("InvalidCredentialsException returns generic 401 Unauthorized")
    void shouldReturnUnauthorizedForInvalidCredentials() {
        var response = handler.handleInvalidCredentials(new InvalidCredentialsException(), request);

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(401, response.getBody().status());
        assertEquals("Invalid email or password", response.getBody().message());
    }

    @Test
    @DisplayName("AuthenticationException returns generic 401 Unauthorized")
    void shouldReturnUnauthorizedForAuthenticationException() {
        var response = handler.handleAuthenticationException(
                new BadCredentialsException("Bad credentials"), request
        );

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(401, response.getBody().status());
        assertEquals("Authentication failed", response.getBody().message());
    }

    @Test
    @DisplayName("AccessDeniedException returns 403 Forbidden")
    void shouldReturnForbiddenForAccessDenied() {
        var response = handler.handleAccessDenied(new AccessDeniedException("Access Denied"), request);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(403, response.getBody().status());
        assertEquals("Access denied", response.getBody().message());
    }

    @Test
    @DisplayName("EmailAlreadyRegisteredException returns 409 Conflict")
    void shouldReturnConflictForDuplicateEmail() {
        var response = handler.handleDuplicateEmail(new EmailAlreadyRegisteredException(), request);

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(409, response.getBody().status());
        assertEquals("An account with this email already exists", response.getBody().message());
    }
}
