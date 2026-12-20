
package com.commercescale.identity.service;

import com.commercescale.identity.entity.RefreshToken;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.entity.UserStatus;
import com.commercescale.identity.repository.RefreshTokenRepository;
import com.commercescale.identity.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
public class AccountLifecycleService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;

    public AccountLifecycleService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
    }

    @Transactional
    public void changeUserStatus(Long userId, UserStatus newStatus) {

        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException("Invalid user ID");
        }

        if (newStatus == null) {
            throw new IllegalArgumentException(
                    "User status cannot be null"
            );
        }

        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() ->
                        new IllegalArgumentException("User not found")
                );

        if (user.getStatus() == newStatus) {
            return;
        }

        user.changeStatus(newStatus);

        if (newStatus != UserStatus.ACTIVE) {

            List<RefreshToken> activeTokens =
                    refreshTokenRepository.findAllActiveByUserIdForUpdate(
                            userId
                    );

            Instant revokedAt = Instant.now();

            for (RefreshToken token : activeTokens) {
                token.revoke(revokedAt);
            }
        }
    }
}
