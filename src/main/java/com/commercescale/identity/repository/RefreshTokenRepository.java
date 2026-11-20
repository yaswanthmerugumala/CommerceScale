
package com.commercescale.identity.repository;

import com.commercescale.identity.entity.RefreshToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

    List<RefreshToken> findAllByExpiresAtBefore(Instant now);
}
