
package com.commercescale.identity.service;

import com.commercescale.identity.entity.RefreshToken;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.entity.UserStatus;
import com.commercescale.identity.repository.RefreshTokenRepository;
import com.commercescale.identity.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Testcontainers
class RefreshTokenServiceIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17")
                    .withDatabaseName("commercescale_test")
                    .withUsername("test_user")
                    .withPassword("test_password");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);

        registry.add(
                "app.jwt.secret",
                () -> Base64.getEncoder().encodeToString(new byte[32])
        );
    }

    @Autowired
    private RefreshTokenService refreshTokenService;

    @Autowired
    private RefreshTokenCleanupService cleanupService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private User createUser(String prefix) {
        return userRepository.saveAndFlush(
                new User(
                        prefix + "-" + UUID.randomUUID() + "@example.com",
                        "test-password-hash"
                )
        );
    }

    private String hashForTest(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");

            return HexFormat.of().formatHex(
                    digest.digest(
                            rawToken.getBytes(StandardCharsets.UTF_8)
                    )
            );

        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @Test
    void reusingRefreshToken_shouldRevokeEntireFamilyAndCommitChanges() {

        User user = createUser("integration");

        RefreshTokenService.IssuedRefreshToken initialToken =
                refreshTokenService.createRefreshToken(user);

        RefreshTokenService.RotatedRefreshToken rotatedToken =
                refreshTokenService.rotateRefreshToken(initialToken.token());

        assertNotNull(rotatedToken.token());

        List<RefreshToken> activeTokens =
                refreshTokenRepository.findAllByUserIdAndRevokedAtIsNull(
                        user.getId()
                );

        assertEquals(1, activeTokens.size());

        UUID familyId = activeTokens.get(0).getFamilyId();

        assertThrows(
                RefreshTokenReuseException.class,
                () -> refreshTokenService.rotateRefreshToken(
                        initialToken.token()
                )
        );

        List<RefreshToken> remainingActiveTokens =
                refreshTokenRepository.findAllByFamilyIdAndRevokedAtIsNull(
                        familyId
                );

        assertTrue(
                remainingActiveTokens.isEmpty(),
                "All tokens in the reused token family must be revoked"
        );
    }

    @Test
    void concurrentRefreshRequests_shouldAllowOneRotationAndRevokeFamily()
            throws Exception {

        User user = createUser("concurrent");

        RefreshTokenService.IssuedRefreshToken initialToken =
                refreshTokenService.createRefreshToken(user);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        AtomicInteger successfulRotations = new AtomicInteger();
        AtomicInteger reuseDetections = new AtomicInteger();

        try {
            Future<?> first = executor.submit(() -> {
                ready.countDown();
                start.await();

                try {
                    refreshTokenService.rotateRefreshToken(
                            initialToken.token()
                    );
                    successfulRotations.incrementAndGet();
                } catch (RefreshTokenReuseException exception) {
                    reuseDetections.incrementAndGet();
                }

                return null;
            });

            Future<?> second = executor.submit(() -> {
                ready.countDown();
                start.await();

                try {
                    refreshTokenService.rotateRefreshToken(
                            initialToken.token()
                    );
                    successfulRotations.incrementAndGet();
                } catch (RefreshTokenReuseException exception) {
                    reuseDetections.incrementAndGet();
                }

                return null;
            });

            assertTrue(ready.await(10, TimeUnit.SECONDS));

            start.countDown();

            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);

            assertEquals(
                    1,
                    successfulRotations.get(),
                    "Exactly one request should rotate the original token"
            );

            assertEquals(
                    1,
                    reuseDetections.get(),
                    "The second request should detect token reuse"
            );

            List<RefreshToken> activeTokens =
                    refreshTokenRepository.findAllByUserIdAndRevokedAtIsNull(
                            user.getId()
                    );

            assertTrue(
                    activeTokens.isEmpty(),
                    "Concurrent reuse must leave no active refresh tokens"
            );

        } finally {
            start.countDown();
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(10, TimeUnit.SECONDS),
                    "Executor should terminate"
            );
        }
    }

    @Test
    void revokeRefreshToken_shouldPersistRevocationInDatabase() {

        User user = createUser("logout");

        RefreshTokenService.IssuedRefreshToken issuedToken =
                refreshTokenService.createRefreshToken(user);

        assertEquals(
                1,
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .size()
        );

        refreshTokenService.revokeRefreshToken(
                issuedToken.token(),
                user.getId()
        );

        List<RefreshToken> activeTokens =
                refreshTokenRepository.findAllByUserIdAndRevokedAtIsNull(
                        user.getId()
                );

        assertTrue(
                activeTokens.isEmpty(),
                "The refresh token revocation must persist in PostgreSQL"
        );
    }

    @Test
    void revokeRefreshToken_whenCalledRepeatedly_shouldRemainSuccessful() {

        User user = createUser("repeated-logout");

        RefreshTokenService.IssuedRefreshToken issuedToken =
                refreshTokenService.createRefreshToken(user);

        refreshTokenService.revokeRefreshToken(
                issuedToken.token(),
                user.getId()
        );

        assertDoesNotThrow(
                () -> refreshTokenService.revokeRefreshToken(
                        issuedToken.token(),
                        user.getId()
                )
        );

        assertTrue(
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .isEmpty()
        );
    }

    @Test
    void revokeRefreshToken_whenCalledByAnotherUser_shouldNotRevokeToken() {

        User tokenOwner = createUser("token-owner");
        User anotherUser = createUser("another-user");

        RefreshTokenService.IssuedRefreshToken issuedToken =
                refreshTokenService.createRefreshToken(tokenOwner);

        refreshTokenService.revokeRefreshToken(
                issuedToken.token(),
                anotherUser.getId()
        );

        List<RefreshToken> activeTokens =
                refreshTokenRepository.findAllByUserIdAndRevokedAtIsNull(
                        tokenOwner.getId()
                );

        assertEquals(
                1,
                activeTokens.size(),
                "Another user must not be able to revoke this token"
        );
    }

    @Test
    void revokeAllRefreshTokens_shouldRevokeAllSessionsOfUserOnly() {

        User user = createUser("logout-all");
        User anotherUser = createUser("unaffected-user");

        refreshTokenService.createRefreshToken(user);
        refreshTokenService.createRefreshToken(user);
        refreshTokenService.createRefreshToken(user);

        refreshTokenService.createRefreshToken(anotherUser);

        assertEquals(
                3,
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .size()
        );

        assertEquals(
                1,
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(anotherUser.getId())
                        .size()
        );

        refreshTokenService.revokeAllRefreshTokens(user.getId());

        assertTrue(
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .isEmpty(),
                "All active sessions of the requested user must be revoked"
        );

        assertEquals(
                1,
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(anotherUser.getId())
                        .size(),
                "Other users' sessions must remain active"
        );
    }

    @Test
    void revokeAllRefreshTokens_shouldMakeExistingTokensUnusable() {

        User user = createUser("logout-all-rejection");

        RefreshTokenService.IssuedRefreshToken issued =
                refreshTokenService.createRefreshToken(user);

        refreshTokenService.revokeAllRefreshTokens(user.getId());

        assertThrows(
                RefreshTokenReuseException.class,
                () -> refreshTokenService.rotateRefreshToken(issued.token())
        );
    }

    @Test
    void reusingOneFamily_shouldNotRevokeAnotherFamily() {

        User user = createUser("family-isolation");

        RefreshTokenService.IssuedRefreshToken firstFamily =
                refreshTokenService.createRefreshToken(user);

        RefreshTokenService.IssuedRefreshToken secondFamily =
                refreshTokenService.createRefreshToken(user);

        refreshTokenService.rotateRefreshToken(firstFamily.token());

        assertThrows(
                RefreshTokenReuseException.class,
                () -> refreshTokenService.rotateRefreshToken(firstFamily.token())
        );

        List<RefreshToken> activeTokens =
                refreshTokenRepository.findAllByUserIdAndRevokedAtIsNull(
                        user.getId()
                );

        assertEquals(
                1,
                activeTokens.size(),
                "The independent refresh-token family must remain active"
        );

        assertDoesNotThrow(
                () -> refreshTokenService.rotateRefreshToken(secondFamily.token())
        );
    }

    @Test
    void cleanupExpiredTokens_shouldDeleteOldTokensAndPreserveRecentAndActiveTokens() {

        User user = createUser("cleanup");

        RefreshTokenService.IssuedRefreshToken oldExpiredIssued =
                refreshTokenService.createRefreshToken(user);

        RefreshTokenService.IssuedRefreshToken recentRevokedIssued =
                refreshTokenService.createRefreshToken(user);

        RefreshTokenService.IssuedRefreshToken activeIssued =
                refreshTokenService.createRefreshToken(user);

        RefreshToken oldExpiredToken = refreshTokenRepository
                .findByTokenHash(hashForTest(oldExpiredIssued.token()))
                .orElseThrow();

        RefreshToken recentRevokedToken = refreshTokenRepository
                .findByTokenHash(hashForTest(recentRevokedIssued.token()))
                .orElseThrow();

        RefreshToken activeToken = refreshTokenRepository
                .findByTokenHash(hashForTest(activeIssued.token()))
                .orElseThrow();

        Instant now = Instant.now();
        Instant cutoff = now.minus(90, ChronoUnit.DAYS);

        jdbcTemplate.update(
                """
                UPDATE refresh_tokens
                SET expires_at = ?, revoked_at = NULL
                WHERE id = ?
                """,
                Timestamp.from(cutoff.minus(1, ChronoUnit.DAYS)),
                oldExpiredToken.getId()
        );

        jdbcTemplate.update(
                """
                UPDATE refresh_tokens
                SET expires_at = ?, revoked_at = ?
                WHERE id = ?
                """,
                Timestamp.from(cutoff.minus(1, ChronoUnit.DAYS)),
                Timestamp.from(now),
                recentRevokedToken.getId()
        );

        int deleted = cleanupService.cleanupExpiredTokens();

        assertEquals(
                1,
                deleted,
                "Only the old expired token should be deleted"
        );

        assertFalse(
                refreshTokenRepository.existsById(oldExpiredToken.getId()),
                "Old expired tokens should be deleted"
        );

        assertTrue(
                refreshTokenRepository.existsById(recentRevokedToken.getId()),
                "Recently revoked tokens should be retained"
        );

        assertTrue(
                refreshTokenRepository.existsById(activeToken.getId()),
                "Active tokens should be retained"
        );
    }

    @Test
    void inactiveUserRefresh_shouldRevokeAllActiveTokensAndRejectRotation() {

        User user = createUser("inactive-refresh");

        RefreshTokenService.IssuedRefreshToken firstToken =
                refreshTokenService.createRefreshToken(user);

        refreshTokenService.createRefreshToken(user);
        refreshTokenService.createRefreshToken(user);

        assertEquals(
                3,
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .size()
        );

        jdbcTemplate.update(
                """
                UPDATE app_users
                SET status = ?
                WHERE id = ?
                """,
                UserStatus.SUSPENDED.name(),
                user.getId()
        );

        assertThrows(
                InvalidRefreshTokenException.class,
                () -> refreshTokenService.rotateRefreshToken(
                        firstToken.token()
                )
        );

        assertTrue(
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .isEmpty(),
                "All active refresh tokens must be revoked for an inactive account"
        );
    }

    @Test
    void disabledUserRefresh_shouldRejectRotationAndRevokeSessions() {

        User user = createUser("disabled-refresh");

        RefreshTokenService.IssuedRefreshToken issuedToken =
                refreshTokenService.createRefreshToken(user);

        jdbcTemplate.update(
                """
                UPDATE app_users
                SET status = ?
                WHERE id = ?
                """,
                UserStatus.DISABLED.name(),
                user.getId()
        );

        assertThrows(
                InvalidRefreshTokenException.class,
                () -> refreshTokenService.rotateRefreshToken(
                        issuedToken.token()
                )
        );

        assertTrue(
                refreshTokenRepository
                        .findAllByUserIdAndRevokedAtIsNull(user.getId())
                        .isEmpty(),
                "Disabled users must have no active refresh tokens"
        );
    }
}
