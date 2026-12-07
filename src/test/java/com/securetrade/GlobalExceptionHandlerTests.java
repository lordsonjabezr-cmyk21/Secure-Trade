package com.securetrade;

import com.securetrade.exception.GlobalExceptionHandler;
import com.securetrade.identity.service.EmailAlreadyRegisteredException;
import com.securetrade.identity.service.InvalidCredentialsException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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

    @Test
    @DisplayName("MethodArgumentNotValidException populates fieldErrors map")
    void shouldPopulateFieldErrorsOnValidationException() {
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "registerRequest");
        bindingResult.addError(new FieldError("registerRequest", "email", "must be a well-formed email address"));
        bindingResult.addError(new FieldError("registerRequest", "password", "size must be between 12 and 72"));

        MethodArgumentNotValidException exception = mock(MethodArgumentNotValidException.class);
        when(exception.getBindingResult()).thenReturn(bindingResult);

        var response = handler.handleValidationException(exception, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("Request validation failed", response.getBody().message());
        assertNotNull(response.getBody().fieldErrors());
        assertEquals("must be a well-formed email address", response.getBody().fieldErrors().get("email"));
        assertEquals("size must be between 12 and 72", response.getBody().fieldErrors().get("password"));
    }

    @Test
    @DisplayName("ConstraintViolationException returns 400 with fieldErrors")
    void shouldReturnBadRequestWithFieldErrorsForConstraintViolation() {
        ConstraintViolation<?> violation = mock(ConstraintViolation.class);
        Path propertyPath = mock(Path.class);
        when(propertyPath.toString()).thenReturn("deposit.amount");
        when(violation.getPropertyPath()).thenReturn(propertyPath);
        when(violation.getMessage()).thenReturn("must be greater than 0");

        var response = handler.handleConstraintViolation(
                new ConstraintViolationException(Set.of(violation)), request
        );

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("must be greater than 0", response.getBody().fieldErrors().get("amount"));
    }

    @Test
    @DisplayName("Malformed JSON, type mismatch, and missing param return 400 Bad Request")
    void shouldReturnBadRequestForMalformedOrInvalidParams() {
        var notReadable = handler.handleMessageNotReadable(
                mock(HttpMessageNotReadableException.class), request);
        assertEquals(HttpStatus.BAD_REQUEST, notReadable.getStatusCode());
        assertEquals("Malformed request body", notReadable.getBody().message());

        var mismatch = handler.handleTypeMismatch(
                new MethodArgumentTypeMismatchException("abc", Integer.class, "page", mock(MethodParameter.class), new NumberFormatException()),
                request
        );
        assertEquals(HttpStatus.BAD_REQUEST, mismatch.getStatusCode());
        assertEquals("Invalid parameter format", mismatch.getBody().message());

        var missing = handler.handleMissingParameter(
                new MissingServletRequestParameterException("currency", "String"),
                request
        );
        assertEquals(HttpStatus.BAD_REQUEST, missing.getStatusCode());
        assertEquals("Missing required request parameter", missing.getBody().message());
    }

    @Test
    @DisplayName("NoResourceFoundException returns 404 Not Found")
    void shouldReturnNotFoundForMissingResource() {
        var response = handler.handleNotFound(
                new NoResourceFoundException(HttpMethod.GET, "/api/v1/nonexistent", "/api/v1/nonexistent"),
                request
        );

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(404, response.getBody().status());
        assertEquals("Resource not found", response.getBody().message());
    }

    @Test
    @DisplayName("HttpRequestMethodNotSupportedException returns 405 Method Not Allowed")
    void shouldReturnMethodNotAllowedForUnsupportedHttpMethod() {
        var response = handler.handleMethodNotSupported(
                new HttpRequestMethodNotSupportedException("DELETE"),
                request
        );

        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(405, response.getBody().status());
        assertEquals("HTTP method not supported", response.getBody().message());
    }
}
