
package com.commercescale.identity.service;

import com.commercescale.identity.entity.RefreshToken;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.repository.RefreshTokenRepository;
import com.commercescale.identity.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceTest {

    @Mock
    private RefreshTokenRepository refreshTokenRepository;

    @Mock
    private UserRepository userRepository;

    private RefreshTokenService refreshTokenService;
    private User user;

    @BeforeEach
    void setUp() {
        refreshTokenService = new RefreshTokenService(
                refreshTokenRepository,
                userRepository
        );

        user = new User("test@example.com", "hashed-password");

        ReflectionTestUtils.setField(user, "id", 1L);
    }

    @Test
    void createRefreshToken_shouldGenerateAndSaveHashedToken() throws Exception {

        when(userRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(user));

        RefreshTokenService.IssuedRefreshToken result =
                refreshTokenService.createRefreshToken(user);

        assertNotNull(result.token());
        assertEquals(43, result.token().length());
        assertNotNull(result.expiresAt());
        assertTrue(result.expiresAt().isAfter(Instant.now()));

        ArgumentCaptor<RefreshToken> captor =
                ArgumentCaptor.forClass(RefreshToken.class);

        verify(refreshTokenRepository).save(captor.capture());

        RefreshToken savedToken = captor.getValue();

        assertEquals(user, savedToken.getUser());
        assertEquals(result.expiresAt(), savedToken.getExpiresAt());
        assertNotNull(savedToken.getFamilyId());
        assertEquals(64, savedToken.getTokenHash().length());
        assertEquals(sha256(result.token()), savedToken.getTokenHash());

        verify(userRepository).findByIdForUpdate(1L);
    }

    @Test
    void rotateRefreshToken_shouldRevokeOldTokenAndCreateReplacement() {

        when(userRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(user));

        String rawToken = "existing-refresh-token";
        String tokenHash = sha256(rawToken);
        UUID familyId = UUID.randomUUID();
        Instant originalExpiry = Instant.now().plusSeconds(3600);

        RefreshToken existingToken = new RefreshToken(
                user,
                tokenHash,
                familyId,
                originalExpiry
        );

        when(refreshTokenRepository.findUserIdByTokenHash(tokenHash))
                .thenReturn(Optional.of(1L));

        when(refreshTokenRepository.findByTokenHashForUpdate(tokenHash))
                .thenReturn(Optional.of(existingToken));

        RefreshTokenService.RotatedRefreshToken result =
                refreshTokenService.rotateRefreshToken(rawToken);

        assertEquals(user.getId(), result.userId());
        assertEquals(user.getEmail(), result.email());
        assertNotNull(result.token());
        assertNotEquals(rawToken, result.token());
        assertEquals(originalExpiry, result.expiresAt());
        assertNotNull(existingToken.getRevokedAt());

        ArgumentCaptor<RefreshToken> captor =
                ArgumentCaptor.forClass(RefreshToken.class);

        verify(refreshTokenRepository).save(captor.capture());

        RefreshToken replacement = captor.getValue();

        assertEquals(familyId, replacement.getFamilyId());
        assertEquals(user, replacement.getUser());
        assertEquals(originalExpiry, replacement.getExpiresAt());
        assertEquals(sha256(result.token()), replacement.getTokenHash());

        verify(userRepository).findByIdForUpdate(1L);
    }

    @Test
    void rotateRefreshToken_whenTokenWasAlreadyRevoked_shouldRevokeActiveFamily() {

        when(userRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(user));

        String rawToken = "previously-used-token";
        String tokenHash = sha256(rawToken);
        UUID familyId = UUID.randomUUID();
        Instant expiry = Instant.now().plusSeconds(3600);

        RefreshToken reusedToken = new RefreshToken(
                user, tokenHash, familyId, expiry
        );

        reusedToken.revoke(Instant.now().minusSeconds(60));

        RefreshToken activeToken = new RefreshToken(
                user, "another-token-hash", familyId, expiry
        );

        when(refreshTokenRepository.findUserIdByTokenHash(tokenHash))
                .thenReturn(Optional.of(1L));

        when(refreshTokenRepository.findByTokenHashForUpdate(tokenHash))
                .thenReturn(Optional.of(reusedToken));

        when(refreshTokenRepository.findAllActiveByFamilyIdForUpdate(familyId))
                .thenReturn(List.of(activeToken));

        assertThrows(
                RefreshTokenReuseException.class,
                () -> refreshTokenService.rotateRefreshToken(rawToken)
        );

        assertNotNull(activeToken.getRevokedAt());

        verify(refreshTokenRepository)
                .findAllActiveByFamilyIdForUpdate(familyId);

        verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
    }

    @Test
    void rotateRefreshToken_whenTokenDoesNotExist_shouldThrowInvalidToken() {

        String rawToken = "unknown-refresh-token";
        String tokenHash = sha256(rawToken);

        when(refreshTokenRepository.findUserIdByTokenHash(tokenHash))
                .thenReturn(Optional.empty());

        assertThrows(
                InvalidRefreshTokenException.class,
                () -> refreshTokenService.rotateRefreshToken(rawToken)
        );

        verify(userRepository, never()).findByIdForUpdate(anyLong());
        verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
    }

    @Test
    void rotateRefreshToken_whenTokenIsExpired_shouldThrowInvalidToken() {

        when(userRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(user));

        String rawToken = "expired-refresh-token";
        String tokenHash = sha256(rawToken);

        RefreshToken expiredToken = new RefreshToken(
                user,
                tokenHash,
                UUID.randomUUID(),
                Instant.now().minusSeconds(60)
        );

        when(refreshTokenRepository.findUserIdByTokenHash(tokenHash))
                .thenReturn(Optional.of(1L));

        when(refreshTokenRepository.findByTokenHashForUpdate(tokenHash))
                .thenReturn(Optional.of(expiredToken));

        assertThrows(
                InvalidRefreshTokenException.class,
                () -> refreshTokenService.rotateRefreshToken(rawToken)
        );

        assertNull(expiredToken.getRevokedAt());
        verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
    }

    @Test
    void rotateRefreshToken_whenInputIsBlank_shouldThrowInvalidToken() {

        assertThrows(
                InvalidRefreshTokenException.class,
                () -> refreshTokenService.rotateRefreshToken(" ")
        );

        verifyNoInteractions(refreshTokenRepository);
        verifyNoInteractions(userRepository);
    }

    @Test
    void revokeRefreshToken_shouldRevokeTokenBelongingToUser() {

        when(userRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(user));

        String rawToken = "logout-refresh-token";
        String tokenHash = sha256(rawToken);

        RefreshToken token = new RefreshToken(
                user,
                tokenHash,
                UUID.randomUUID(),
                Instant.now().plusSeconds(3600)
        );

        when(refreshTokenRepository.findUserIdByTokenHash(tokenHash))
                .thenReturn(Optional.of(1L));

        when(refreshTokenRepository.findByTokenHashForUpdate(tokenHash))
                .thenReturn(Optional.of(token));

        refreshTokenService.revokeRefreshToken(rawToken, user.getId());

        assertNotNull(token.getRevokedAt());

        verify(userRepository).findByIdForUpdate(user.getId());
        verify(refreshTokenRepository).findByTokenHashForUpdate(tokenHash);
    }

    @Test
    void revokeRefreshToken_whenCalledRepeatedly_shouldRemainRevoked() {

        when(userRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(user));

        String rawToken = "repeated-logout-token";
        String tokenHash = sha256(rawToken);

        RefreshToken token = new RefreshToken(
                user,
                tokenHash,
                UUID.randomUUID(),
                Instant.now().plusSeconds(3600)
        );

        Instant originalRevocationTime = Instant.now().minusSeconds(30);
        token.revoke(originalRevocationTime);

        when(refreshTokenRepository.findUserIdByTokenHash(tokenHash))
                .thenReturn(Optional.of(1L));

        when(refreshTokenRepository.findByTokenHashForUpdate(tokenHash))
                .thenReturn(Optional.of(token));

        refreshTokenService.revokeRefreshToken(rawToken, user.getId());

        assertEquals(originalRevocationTime, token.getRevokedAt());
    }

    @Test
    void revokeRefreshToken_whenTokenBelongsToAnotherUser_shouldNotRevokeIt() {

        String rawToken = "another-users-token";
        String tokenHash = sha256(rawToken);

        RefreshToken token = new RefreshToken(
                user,
                tokenHash,
                UUID.randomUUID(),
                Instant.now().plusSeconds(3600)
        );

        when(refreshTokenRepository.findUserIdByTokenHash(tokenHash))
                .thenReturn(Optional.of(1L));

        refreshTokenService.revokeRefreshToken(rawToken, 999L);

        assertNull(token.getRevokedAt());

        verifyNoInteractions(userRepository);
        verify(refreshTokenRepository, never())
                .findByTokenHashForUpdate(anyString());
    }

    @Test
    void revokeRefreshToken_whenTokenDoesNotExist_shouldNotThrowException() {

        String rawToken = "unknown-logout-token";
        String tokenHash = sha256(rawToken);

        when(refreshTokenRepository.findUserIdByTokenHash(tokenHash))
                .thenReturn(Optional.empty());

        assertDoesNotThrow(
                () -> refreshTokenService.revokeRefreshToken(rawToken, user.getId())
        );
    }

    @Test
    void revokeAllRefreshTokens_shouldRevokeAllActiveTokensForUser() {

        when(userRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(user));

        Instant expiry = Instant.now().plusSeconds(3600);

        RefreshToken firstToken = new RefreshToken(
                user, "first-token-hash", UUID.randomUUID(), expiry
        );

        RefreshToken secondToken = new RefreshToken(
                user, "second-token-hash", UUID.randomUUID(), expiry
        );

        when(refreshTokenRepository.findAllActiveByUserIdForUpdate(user.getId()))
                .thenReturn(List.of(firstToken, secondToken));

        refreshTokenService.revokeAllRefreshTokens(user.getId());

        assertNotNull(firstToken.getRevokedAt());
        assertNotNull(secondToken.getRevokedAt());

        verify(userRepository).findByIdForUpdate(user.getId());

        verify(refreshTokenRepository)
                .findAllActiveByUserIdForUpdate(user.getId());
    }

    @Test
    void revokeAllRefreshTokens_shouldNotChangeAlreadyRevokedTokens() {

        when(userRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(user));

        Instant expiry = Instant.now().plusSeconds(3600);

        RefreshToken activeToken = new RefreshToken(
                user, "active-token-hash", UUID.randomUUID(), expiry
        );

        RefreshToken alreadyRevokedToken = new RefreshToken(
                user, "revoked-token-hash", UUID.randomUUID(), expiry
        );

        Instant originalRevocationTime = Instant.now().minusSeconds(60);
        alreadyRevokedToken.revoke(originalRevocationTime);

        when(refreshTokenRepository.findAllActiveByUserIdForUpdate(user.getId()))
                .thenReturn(List.of(activeToken));

        refreshTokenService.revokeAllRefreshTokens(user.getId());

        assertNotNull(activeToken.getRevokedAt());
        assertEquals(originalRevocationTime, alreadyRevokedToken.getRevokedAt());
    }

    private static String sha256(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));

            return java.util.HexFormat.of().formatHex(hash);

        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
