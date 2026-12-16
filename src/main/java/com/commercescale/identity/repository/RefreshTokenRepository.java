
package com.commercescale.identity.repository;

import com.commercescale.identity.entity.RefreshToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository
        extends JpaRepository<RefreshToken, Long> {

    // Non-locking lookup to identify the token owner without loading the entity.
    @Query("""
            SELECT rt.user.id FROM RefreshToken rt
            WHERE rt.tokenHash = :tokenHash
            """)
    Optional<Long> findUserIdByTokenHash(
            @Param("tokenHash") String tokenHash
    );

    // Existing non-locking entity lookup.
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    // Lock a specific refresh token.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT rt FROM RefreshToken rt
            WHERE rt.tokenHash = :tokenHash
            """)
    Optional<RefreshToken> findByTokenHashForUpdate(
            @Param("tokenHash") String tokenHash
    );

    // Lock all active tokens belonging to a token family.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT rt FROM RefreshToken rt
            WHERE rt.familyId = :familyId
            AND rt.revokedAt IS NULL
            """)
    List<RefreshToken> findAllActiveByFamilyIdForUpdate(
            @Param("familyId") UUID familyId
    );

    // Lock all active tokens belonging to a user.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT rt FROM RefreshToken rt
            WHERE rt.user.id = :userId
            AND rt.revokedAt IS NULL
            """)
    List<RefreshToken> findAllActiveByUserIdForUpdate(
            @Param("userId") Long userId
    );

    List<RefreshToken> findAllByFamilyIdAndRevokedAtIsNull(UUID familyId);

    List<RefreshToken> findAllByUserIdAndRevokedAtIsNull(Long userId);

    /**
     * Deletes one bounded batch of refresh tokens whose expiry and,
     * when present, revocation timestamps are older than the cutoff.
     *
     * SKIP LOCKED allows multiple application instances to process
     * separate batches without waiting for each other's row locks.
     */
    @Modifying
    @Transactional
    @Query(value = """
            WITH candidates AS (
                SELECT id
                FROM refresh_tokens
                WHERE expires_at < :cutoff
                  AND (revoked_at IS NULL OR revoked_at < :cutoff)
                ORDER BY expires_at
                LIMIT :batchSize
                FOR UPDATE SKIP LOCKED
            )
            DELETE FROM refresh_tokens rt
            USING candidates c
            WHERE rt.id = c.id
            """, nativeQuery = true)
    int deleteExpiredTokensBatch(
            @Param("cutoff") Instant cutoff,
            @Param("batchSize") int batchSize
    );
}
