
package com.commercescale.identity.controller;

import com.commercescale.identity.dto.CurrentUserResponse;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.repository.UserRepository;
import com.commercescale.identity.security.LoginRateLimiter;
import com.commercescale.identity.service.CurrentUserService;
import com.commercescale.identity.service.EmailAlreadyExistsException;
import com.commercescale.identity.service.LoginService;
import com.commercescale.identity.service.RefreshTokenService;
import com.commercescale.identity.service.RegistrationService;
import com.commercescale.identity.service.InvalidRefreshTokenException;
import com.commercescale.identity.service.RefreshTokenReuseException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AuthController.class)
@AutoConfigureMockMvc(addFilters = false)
class AuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RegistrationService registrationService;

    @MockitoBean
    private LoginService loginService;

    @MockitoBean
    private CurrentUserService currentUserService;

    @MockitoBean
    private RefreshTokenService refreshTokenService;

    @MockitoBean
    private LoginRateLimiter loginRateLimiter;

    @MockitoBean
    private UserRepository userRepository;

    @BeforeEach
    void allowLoginRequests() {
        when(loginRateLimiter.checkLimit(anyString()))
                .thenReturn(new LoginRateLimiter.RateLimitResult(true, 0));
    }

    private RequestPostProcessor authenticatedRequest() {
        Authentication authentication = mock(Authentication.class);

        when(currentUserService.getCurrentUser(any(Authentication.class)))
                .thenReturn(new CurrentUserResponse(42L, "test@example.com"));

        return request -> {
            request.setUserPrincipal(authentication);
            return request;
        };
    }

    // REGISTRATION TESTS

    @Test
    void shouldRegisterUserSuccessfully() throws Exception {

        when(registrationService.register(any()))
                .thenReturn(new User(
                        "test@example.com",
                        "hashed-password"
                ));

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "email": "test@example.com",
                                    "password": "SecurePass123"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email")
                        .value("test@example.com"));

        verify(registrationService).register(any());
    }

    @Test
    void shouldReturnConflictWhenEmailAlreadyExists() throws Exception {

        when(registrationService.register(any()))
                .thenThrow(new EmailAlreadyExistsException(
                        "Email is already registered"
                ));

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "email": "test@example.com",
                                    "password": "SecurePass123"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("Email is already registered"));
    }

    @Test
    void shouldReturnBadRequestForInvalidInput() throws Exception {

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "email": "invalid-email",
                                    "password": "123"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.email").exists())
                .andExpect(jsonPath("$.fieldErrors.password").exists());

        verifyNoInteractions(registrationService);
    }

    @Test
    void shouldNeverExposePasswordHashInResponse() throws Exception {

        when(registrationService.register(any()))
                .thenReturn(new User(
                        "test@example.com",
                        "hashed-password"
                ));

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "email": "test@example.com",
                                    "password": "SecurePass123"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist());
    }

    // LOGIN TESTS

    @Test
    void shouldLoginSuccessfully() throws Exception {

        Instant refreshTokenExpiry =
                Instant.parse("2026-12-20T00:00:00Z");

        when(loginService.login(any()))
                .thenReturn(new LoginService.LoginResponse(
                        "test-access-token",
                        "test-refresh-token",
                        "Bearer",
                        900,
                        refreshTokenExpiry
                ));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "email": "test@example.com",
                                    "password": "SecurePass123"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken")
                        .value("test-access-token"))
                .andExpect(jsonPath("$.refreshToken")
                        .value("test-refresh-token"))
                .andExpect(jsonPath("$.tokenType")
                        .value("Bearer"))
                .andExpect(jsonPath("$.expiresIn")
                        .value(900))
                .andExpect(jsonPath("$.refreshTokenExpiresAt")
                        .value("2026-12-20T00:00:00Z"));

        verify(loginService).login(any());
    }

    @Test
    void shouldRejectInvalidLoginInput() throws Exception {

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "email": "invalid-email",
                                    "password": ""
                                }
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(loginService);
    }

    // REFRESH TOKEN TESTS

    @Test
    void shouldRefreshTokensSuccessfully() throws Exception {

        Instant expiry = Instant.parse("2027-01-14T00:00:00Z");

        when(loginService.refresh("old-refresh-token"))
                .thenReturn(new LoginService.RefreshResponse(
                        "new-access-token",
                        "new-refresh-token",
                        "Bearer",
                        900,
                        expiry
                ));

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "refreshToken": "old-refresh-token"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken")
                        .value("new-access-token"))
                .andExpect(jsonPath("$.refreshToken")
                        .value("new-refresh-token"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.refreshTokenExpiresAt")
                        .value("2027-01-14T00:00:00Z"));

        verify(loginService).refresh("old-refresh-token");
    }

    @Test
    void shouldRejectInvalidRefreshToken() throws Exception {

        when(loginService.refresh("invalid-refresh-token"))
                .thenThrow(new InvalidRefreshTokenException());

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "refreshToken": "invalid-refresh-token"
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message")
                        .value("Invalid or expired refresh token"));

        verify(loginService).refresh("invalid-refresh-token");
    }

    @Test
    void shouldRejectReusedRefreshToken() throws Exception {

        when(loginService.refresh("reused-refresh-token"))
                .thenThrow(new RefreshTokenReuseException());

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "refreshToken": "reused-refresh-token"
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message")
                        .value("Invalid or expired refresh token"));

        verify(loginService).refresh("reused-refresh-token");
    }

    // LOGOUT TESTS

    @Test
    void shouldLogoutSuccessfully() throws Exception {

        mockMvc.perform(post("/api/v1/auth/logout")
                        .with(authenticatedRequest())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "refreshToken": "test-refresh-token"
                                }
                                """))
                .andExpect(status().isNoContent());

        verify(currentUserService).getCurrentUser(any(Authentication.class));

        verify(refreshTokenService).revokeRefreshToken(
                "test-refresh-token",
                42L
        );
    }

    @Test
    void shouldRejectLogoutWithInvalidRequest() throws Exception {

        mockMvc.perform(post("/api/v1/auth/logout")
                        .with(authenticatedRequest())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "refreshToken": ""
                                }
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(refreshTokenService);
    }

    @Test
    void shouldLogoutAllSessionsSuccessfully() throws Exception {

        mockMvc.perform(post("/api/v1/auth/logout-all")
                        .with(authenticatedRequest()))
                .andExpect(status().isNoContent());

        verify(currentUserService).getCurrentUser(any(Authentication.class));

        verify(refreshTokenService).revokeAllRefreshTokens(42L);
    }
}
