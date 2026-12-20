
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
class AccountLifecycleServiceIntegrationTest
        extends AbstractPostgresIntegrationTest {

    private static final String RAW_PASSWORD = "TestPassword123!";

    @Autowired
    private AccountLifecycleService accountLifecycleService;

    @Autowired
    private LoginService loginService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private User createActiveUser() {
        String email = "lifecycle-" + UUID.randomUUID() + "@example.com";

        return userRepository.saveAndFlush(
                new User(
                        email,
                        passwordEncoder.encode(RAW_PASSWORD)
                )
        );
    }

    private void createTwoActiveRefreshTokens(User user) {
        LoginRequest request = new LoginRequest(
                user.getEmail(),
                RAW_PASSWORD
        );

        loginService.login(request);
        loginService.login(request);

        assertEquals(
                2,
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .size()
        );
    }

    @Test
    void suspendingUser_shouldRevokeAllActiveRefreshTokens() {
        User user = createActiveUser();
        createTwoActiveRefreshTokens(user);

        accountLifecycleService.changeUserStatus(
                user.getId(),
                UserStatus.SUSPENDED
        );

        User updatedUser = userRepository.findById(user.getId())
                .orElseThrow();

        assertEquals(UserStatus.SUSPENDED, updatedUser.getStatus());

        assertTrue(
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .isEmpty()
        );
    }

    @Test
    void disablingUser_shouldRevokeAllActiveRefreshTokens() {
        User user = createActiveUser();
        createTwoActiveRefreshTokens(user);

        accountLifecycleService.changeUserStatus(
                user.getId(),
                UserStatus.DISABLED
        );

        User updatedUser = userRepository.findById(user.getId())
                .orElseThrow();

        assertEquals(UserStatus.DISABLED, updatedUser.getStatus());

        assertTrue(
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .isEmpty()
        );
    }

    @Test
    void reactivatingUser_shouldNotRestoreRevokedRefreshTokens() {
        User user = createActiveUser();
        createTwoActiveRefreshTokens(user);

        accountLifecycleService.changeUserStatus(
                user.getId(),
                UserStatus.SUSPENDED
        );

        accountLifecycleService.changeUserStatus(
                user.getId(),
                UserStatus.ACTIVE
        );

        User updatedUser = userRepository.findById(user.getId())
                .orElseThrow();

        assertEquals(UserStatus.ACTIVE, updatedUser.getStatus());

        assertTrue(
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .isEmpty()
        );
    }

    @Test
    void changingToExistingStatus_shouldNotRevokeActiveTokens() {
        User user = createActiveUser();
        createTwoActiveRefreshTokens(user);

        accountLifecycleService.changeUserStatus(
                user.getId(),
                UserStatus.ACTIVE
        );

        assertEquals(
                2,
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .size()
        );
    }

    @Test
    void changingStatusForUnknownUser_shouldThrowException() {
        assertThrows(
                IllegalArgumentException.class,
                () -> accountLifecycleService.changeUserStatus(
                        Long.MAX_VALUE,
                        UserStatus.SUSPENDED
                )
        );
    }

    @Test
    void nullStatus_shouldBeRejected() {
        User user = createActiveUser();

        assertThrows(
                IllegalArgumentException.class,
                () -> accountLifecycleService.changeUserStatus(
                        user.getId(),
                        null
                )
        );
    }

    @Test
    void nullUserId_shouldThrowException() {
        assertThrows(
                IllegalArgumentException.class,
                () -> accountLifecycleService.changeUserStatus(
                        null,
                        UserStatus.SUSPENDED
                )
        );
    }

    @Test
    void nonPositiveUserId_shouldThrowException() {
        assertThrows(
                IllegalArgumentException.class,
                () -> accountLifecycleService.changeUserStatus(
                        0L,
                        UserStatus.SUSPENDED
                )
        );
    }

    @Test
    void statusChangeFailure_shouldRollbackStatusAndTokenRevocation() {
        User user = createActiveUser();
        createTwoActiveRefreshTokens(user);

        jdbcTemplate.execute("""
                CREATE FUNCTION test_reject_refresh_token_update()
                RETURNS trigger
                LANGUAGE plpgsql
                AS $$
                BEGIN
                    RAISE EXCEPTION 'Simulated refresh token update failure';
                END;
                $$
                """);

        jdbcTemplate.execute("""
                CREATE TRIGGER test_reject_refresh_token_update
                BEFORE UPDATE ON refresh_tokens
                FOR EACH ROW
                EXECUTE FUNCTION test_reject_refresh_token_update()
                """);

        try {
            assertThrows(
                    RuntimeException.class,
                    () -> accountLifecycleService.changeUserStatus(
                            user.getId(),
                            UserStatus.SUSPENDED
                    )
            );
        } finally {
            jdbcTemplate.execute("""
                    DROP TRIGGER IF EXISTS test_reject_refresh_token_update
                    ON refresh_tokens
                    """);

            jdbcTemplate.execute("""
                    DROP FUNCTION IF EXISTS test_reject_refresh_token_update()
                    """);
        }

        User unchangedUser = userRepository.findById(user.getId())
                .orElseThrow();

        assertEquals(UserStatus.ACTIVE, unchangedUser.getStatus());

        assertEquals(
                2,
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .size()
        );
    }
}
