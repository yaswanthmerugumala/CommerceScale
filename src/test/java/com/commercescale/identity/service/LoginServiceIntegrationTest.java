
package com.commercescale.identity.service;

import com.commercescale.AbstractPostgresIntegrationTest;
import com.commercescale.identity.dto.LoginRequest;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.entity.UserStatus;
import com.commercescale.identity.repository.RefreshTokenRepository;
import com.commercescale.identity.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class LoginServiceIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String RAW_PASSWORD = "TestPassword123!";

    @Autowired
    private LoginService loginService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    private User createUser(UserStatus status) {

        String email = "login-" + UUID.randomUUID() + "@example.com";

        User user = userRepository.saveAndFlush(
                new User(
                        email,
                        passwordEncoder.encode(RAW_PASSWORD)
                )
        );

        jdbcTemplate.update(
                """
                UPDATE app_users
                SET status = ?
                WHERE id = ?
                """,
                status.name(),
                user.getId()
        );

        return user;
    }

    @Test
    void activeUserWithCorrectPassword_shouldLoginSuccessfully() {

        User user = createUser(UserStatus.ACTIVE);

        LoginService.LoginResponse response = loginService.login(
                new LoginRequest(user.getEmail(), RAW_PASSWORD)
        );

        assertNotNull(response.accessToken());
        assertNotNull(response.refreshToken());
        assertEquals("Bearer", response.tokenType());
        assertTrue(response.expiresIn() > 0);

        assertEquals(
                1,
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .size()
        );
    }

    @Test
    void suspendedUserWithCorrectPassword_shouldRejectLogin() {

        User user = createUser(UserStatus.SUSPENDED);

        assertThrows(
                InvalidCredentialsException.class,
                () -> loginService.login(
                        new LoginRequest(user.getEmail(), RAW_PASSWORD)
                )
        );

        assertTrue(
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .isEmpty(),
                "Suspended users must not receive refresh tokens"
        );
    }

    @Test
    void disabledUserWithCorrectPassword_shouldRejectLogin() {

        User user = createUser(UserStatus.DISABLED);

        assertThrows(
                InvalidCredentialsException.class,
                () -> loginService.login(
                        new LoginRequest(user.getEmail(), RAW_PASSWORD)
                )
        );

        assertTrue(
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .isEmpty(),
                "Disabled users must not receive refresh tokens"
        );
    }

    @Test
    void activeUserWithIncorrectPassword_shouldRejectLogin() {

        User user = createUser(UserStatus.ACTIVE);

        assertThrows(
                InvalidCredentialsException.class,
                () -> loginService.login(
                        new LoginRequest(user.getEmail(), "WrongPassword123!")
                )
        );

        assertTrue(
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .isEmpty(),
                "Failed login must not create a refresh token"
        );
    }

    @Test
    void login_shouldNormalizeEmail() {

        User user = createUser(UserStatus.ACTIVE);

        LoginService.LoginResponse response = loginService.login(
                new LoginRequest(
                        "  " + user.getEmail().toUpperCase() + "  ",
                        RAW_PASSWORD
                )
        );

        assertNotNull(response.accessToken());
        assertNotNull(response.refreshToken());
    }
}
