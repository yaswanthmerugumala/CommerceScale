
package com.commercescale.identity.service;

import com.commercescale.identity.entity.RefreshToken;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.repository.RefreshTokenRepository;
import com.commercescale.identity.repository.UserRepository;
import com.commercescale.identity.entity.UserRole;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class RefreshTokenService {

    private static final int TOKEN_BYTES = 32;
    private static final long REFRESH_TOKEN_EXPIRY_DAYS = 30;

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final SecureRandom secureRandom = new SecureRandom();

    public RefreshTokenService(
            RefreshTokenRepository refreshTokenRepository,
            UserRepository userRepository
    ) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public IssuedRefreshToken createRefreshToken(User user) {

        User lockedUser = userRepository.findByIdForUpdate(user.getId())
                .orElseThrow(() -> new IllegalStateException("User no longer exists"));

        UUID familyId = UUID.randomUUID();

        Instant expiresAt = Instant.now()
                .plus(REFRESH_TOKEN_EXPIRY_DAYS, ChronoUnit.DAYS);

        return issueToken(lockedUser, familyId, expiresAt);
    }

    @Transactional(noRollbackFor = RefreshTokenReuseException.class)
    public RotatedRefreshToken rotateRefreshToken(String rawToken) {

        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidRefreshTokenException();
        }

        String tokenHash = hashToken(rawToken);

        // Fetch only the owner ID. Do not load the token entity yet.
        Long userId = refreshTokenRepository.findUserIdByTokenHash(tokenHash)
                .orElseThrow(InvalidRefreshTokenException::new);

        // Acquire the user lock before loading the token entity.
        User lockedUser = userRepository.findByIdForUpdate(userId)
                .orElseThrow(InvalidRefreshTokenException::new);

        // Load and lock the token after obtaining the user lock.
        RefreshToken existingToken = refreshTokenRepository
                .findByTokenHashForUpdate(tokenHash)
                .orElseThrow(InvalidRefreshTokenException::new);

        if (!existingToken.getUser().getId().equals(lockedUser.getId())) {
            throw new InvalidRefreshTokenException();
        }

        Instant now = Instant.now();

        if (existingToken.getRevokedAt() != null) {

            List<RefreshToken> activeFamilyTokens =
                    refreshTokenRepository.findAllActiveByFamilyIdForUpdate(
                            existingToken.getFamilyId()
                    );

            for (RefreshToken token : activeFamilyTokens) {
                token.revoke(now);
            }

            throw new RefreshTokenReuseException();
        }

        if (!existingToken.getExpiresAt().isAfter(now)) {
            throw new InvalidRefreshTokenException();
        }

        existingToken.revoke(now);

        IssuedRefreshToken replacement = issueToken(
                lockedUser,
                existingToken.getFamilyId(),
                existingToken.getExpiresAt()
        );

        return new RotatedRefreshToken(
                lockedUser.getId(),
                lockedUser.getEmail(),
                lockedUser.getRole(),
                replacement.token(),
                replacement.expiresAt()
        );
    }

    /**
     * Revokes one refresh token belonging to the specified user.
     * Unknown tokens and repeated logout requests are harmless.
     */
    @Transactional
    public void revokeRefreshToken(String rawToken, Long userId) {

        if (rawToken == null || rawToken.isBlank() || userId == null) {
            return;
        }

        String tokenHash = hashToken(rawToken);

        // Fetch only the owner ID; do not load the token entity yet.
        Long tokenOwnerId = refreshTokenRepository
                .findUserIdByTokenHash(tokenHash)
                .orElse(null);

        if (tokenOwnerId == null || !tokenOwnerId.equals(userId)) {
            return;
        }

        // Acquire the user lock first.
        if (userRepository.findByIdForUpdate(userId).isEmpty()) {
            return;
        }

        // Load and lock the token after obtaining the user lock.
        RefreshToken token = refreshTokenRepository
                .findByTokenHashForUpdate(tokenHash)
                .orElse(null);

        if (token == null || !token.getUser().getId().equals(userId)) {
            return;
        }

        if (token.getRevokedAt() == null) {
            token.revoke(Instant.now());
        }
    }

    /**
     * Revokes all active refresh tokens belonging to a user.
     */
    @Transactional
    public void revokeAllRefreshTokens(Long userId) {

        if (userId == null) {
            return;
        }

        // Lock the user first to serialize session operations.
        if (userRepository.findByIdForUpdate(userId).isEmpty()) {
            return;
        }

        Instant now = Instant.now();

        List<RefreshToken> activeTokens =
                refreshTokenRepository.findAllActiveByUserIdForUpdate(userId);

        for (RefreshToken token : activeTokens) {
            token.revoke(now);
        }
    }

    private IssuedRefreshToken issueToken(
            User user,
            UUID familyId,
            Instant expiresAt
    ) {

        byte[] randomBytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(randomBytes);

        String rawToken = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(randomBytes);

        String tokenHash = hashToken(rawToken);

        RefreshToken refreshToken = new RefreshToken(
                user,
                tokenHash,
                familyId,
                expiresAt
        );

        refreshTokenRepository.save(refreshToken);

        return new IssuedRefreshToken(rawToken, expiresAt);
    }

    private String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    rawToken.getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hash);

        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 algorithm is unavailable",
                    exception
            );
        }
    }

    public record IssuedRefreshToken(
            String token,
            Instant expiresAt
    ) {
    }

    public record RotatedRefreshToken(
            Long userId,
            String email,
            UserRole role,
            String token,
            Instant expiresAt
    ) {
    }
}
