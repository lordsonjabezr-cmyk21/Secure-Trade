package com.securetrade.security;

import com.securetrade.identity.domain.User;
import com.securetrade.identity.domain.UserRole;
import com.securetrade.identity.domain.UserStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserPrincipalTests {

    private static final UUID TEST_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String TEST_EMAIL = "alice@example.com";

    @Test
    @DisplayName("ACTIVE user principal is enabled and unlocked")
    void activeUserPrincipalIsEnabledAndUnlocked() {
        UserPrincipal principal = new UserPrincipal(TEST_ID, TEST_EMAIL, UserRole.USER, UserStatus.ACTIVE);

        assertTrue(principal.isEnabled());
        assertTrue(principal.isAccountNonLocked());
        assertTrue(principal.isAccountNonExpired());
        assertTrue(principal.isCredentialsNonExpired());
        assertEquals(UserStatus.ACTIVE, principal.getStatus());
    }

    @Test
    @DisplayName("SUSPENDED user principal is disabled and locked")
    void suspendedUserPrincipalIsDisabledAndLocked() {
        UserPrincipal principal = new UserPrincipal(TEST_ID, TEST_EMAIL, UserRole.USER, UserStatus.SUSPENDED);

        assertFalse(principal.isEnabled());
        assertFalse(principal.isAccountNonLocked());
        assertTrue(principal.isAccountNonExpired());
        assertTrue(principal.isCredentialsNonExpired());
        assertEquals(UserStatus.SUSPENDED, principal.getStatus());
    }

    @Test
    @DisplayName("DISABLED user principal is disabled and locked")
    void disabledUserPrincipalIsDisabledAndLocked() {
        UserPrincipal principal = new UserPrincipal(TEST_ID, TEST_EMAIL, UserRole.USER, UserStatus.DISABLED);

        assertFalse(principal.isEnabled());
        assertFalse(principal.isAccountNonLocked());
        assertTrue(principal.isAccountNonExpired());
        assertTrue(principal.isCredentialsNonExpired());
        assertEquals(UserStatus.DISABLED, principal.getStatus());
    }

    @Test
    @DisplayName("USER role produces ROLE_USER authority")
    void userRoleProducesRoleUserAuthority() {
        UserPrincipal principal = new UserPrincipal(TEST_ID, TEST_EMAIL, UserRole.USER, UserStatus.ACTIVE);

        assertEquals(1, principal.getAuthorities().size());
        GrantedAuthority authority = principal.getAuthorities().iterator().next();
        assertEquals("ROLE_USER", authority.getAuthority());
        assertEquals(UserRole.USER, principal.getRole());
    }

    @Test
    @DisplayName("ADMIN role produces ROLE_ADMIN authority")
    void adminRoleProducesRoleAdminAuthority() {
        UserPrincipal principal = new UserPrincipal(TEST_ID, TEST_EMAIL, UserRole.ADMIN, UserStatus.ACTIVE);

        assertEquals(1, principal.getAuthorities().size());
        GrantedAuthority authority = principal.getAuthorities().iterator().next();
        assertEquals("ROLE_ADMIN", authority.getAuthority());
        assertEquals(UserRole.ADMIN, principal.getRole());
    }

    @Test
    @DisplayName("Username returns email")
    void usernameReturnsEmail() {
        UserPrincipal principal = new UserPrincipal(TEST_ID, TEST_EMAIL, UserRole.USER, UserStatus.ACTIVE);

        assertEquals(TEST_EMAIL, principal.getUsername());
        assertEquals(TEST_EMAIL, principal.getEmail());
    }

    @Test
    @DisplayName("UUID is preserved")
    void uuidIsPreserved() {
        UserPrincipal principal = new UserPrincipal(TEST_ID, TEST_EMAIL, UserRole.USER, UserStatus.ACTIVE);

        assertEquals(TEST_ID, principal.getId());
    }

    @Test
    @DisplayName("Principal does not implement or expose password credentials")
    void principalDoesNotImplementOrExposePasswordCredentials() {
        UserPrincipal principal = new UserPrincipal(TEST_ID, TEST_EMAIL, UserRole.USER, UserStatus.ACTIVE);

        assertNull(principal.getPassword());
    }

    @Test
    @DisplayName("Static factory method maps User entity into UserPrincipal")
    void staticFactoryMethodMapsUserEntity() {
        User user = mock(User.class);
        when(user.getId()).thenReturn(TEST_ID);
        when(user.getEmail()).thenReturn(TEST_EMAIL);
        when(user.getRole()).thenReturn(UserRole.ADMIN);
        when(user.getStatus()).thenReturn(UserStatus.ACTIVE);

        UserPrincipal principal = UserPrincipal.from(user);

        assertEquals(TEST_ID, principal.getId());
        assertEquals(TEST_EMAIL, principal.getEmail());
        assertEquals(TEST_EMAIL, principal.getUsername());
        assertEquals(UserRole.ADMIN, principal.getRole());
        assertEquals(UserStatus.ACTIVE, principal.getStatus());
        assertTrue(principal.isEnabled());
        assertTrue(principal.isAccountNonLocked());
        assertTrue(principal.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")));
        assertNull(principal.getPassword());
    }

    @Test
    @DisplayName("Constructor and factory validate non-null arguments")
    void constructorAndFactoryValidateNonNullArguments() {
        assertThrows(NullPointerException.class, () ->
                new UserPrincipal(null, TEST_EMAIL, UserRole.USER, UserStatus.ACTIVE));
        assertThrows(NullPointerException.class, () ->
                new UserPrincipal(TEST_ID, null, UserRole.USER, UserStatus.ACTIVE));
        assertThrows(NullPointerException.class, () ->
                new UserPrincipal(TEST_ID, TEST_EMAIL, null, UserStatus.ACTIVE));
        assertThrows(NullPointerException.class, () ->
                new UserPrincipal(TEST_ID, TEST_EMAIL, UserRole.USER, null));
        assertThrows(NullPointerException.class, () ->
                UserPrincipal.from(null));
    }

    @Test
    @DisplayName("Equals and hashCode are based on user ID")
    void equalsAndHashCodeBasedOnId() {
        UserPrincipal p1 = new UserPrincipal(TEST_ID, TEST_EMAIL, UserRole.USER, UserStatus.ACTIVE);
        UserPrincipal p2 = new UserPrincipal(TEST_ID, "other@example.com", UserRole.ADMIN, UserStatus.DISABLED);
        UUID otherId = UUID.fromString("99999999-9999-9999-9999-999999999999");
        UserPrincipal p3 = new UserPrincipal(otherId, TEST_EMAIL, UserRole.USER, UserStatus.ACTIVE);

        assertEquals(p1, p2);
        assertEquals(p1.hashCode(), p2.hashCode());
        assertNotEquals(p1, p3);
    }
}
