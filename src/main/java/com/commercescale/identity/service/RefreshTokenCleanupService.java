
package com.commercescale.identity.service;

import com.commercescale.identity.repository.RefreshTokenRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Service
public class RefreshTokenCleanupService {

    private static final Logger log =
            LoggerFactory.getLogger(RefreshTokenCleanupService.class);

    private static final int MAX_BATCHES_PER_RUN = 20;

    private final RefreshTokenRepository refreshTokenRepository;
    private final int retentionDays;
    private final int batchSize;

    public RefreshTokenCleanupService(
            RefreshTokenRepository refreshTokenRepository,
            @Value("${app.refresh-token.cleanup.retention-days:90}")
            int retentionDays,
            @Value("${app.refresh-token.cleanup.batch-size:500}")
            int batchSize
    ) {
        if (retentionDays <= 0) {
            throw new IllegalArgumentException(
                    "Refresh-token retention days must be positive"
            );
        }

        if (batchSize <= 0) {
            throw new IllegalArgumentException(
                    "Refresh-token cleanup batch size must be positive"
            );
        }

        this.refreshTokenRepository = refreshTokenRepository;
        this.retentionDays = retentionDays;
        this.batchSize = batchSize;
    }

    public int cleanupExpiredTokens() {

        Instant cutoff = Instant.now()
                .minus(retentionDays, ChronoUnit.DAYS);

        int totalDeleted = 0;
        int batchesProcessed = 0;
        int deleted;

        do {
            deleted = refreshTokenRepository.deleteExpiredTokensBatch(
                    cutoff,
                    batchSize
            );

            totalDeleted += deleted;
            batchesProcessed++;

        } while (
                deleted == batchSize
                        && batchesProcessed < MAX_BATCHES_PER_RUN
        );

        if (totalDeleted > 0) {
            log.info(
                    "Refresh-token cleanup deleted {} records in {} batches",
                    totalDeleted,
                    batchesProcessed
            );
        }

        if (batchesProcessed == MAX_BATCHES_PER_RUN
                && deleted == batchSize) {
            log.warn(
                    "Refresh-token cleanup reached its per-run limit of {} records. "
                            + "Any remaining eligible records will be processed "
                            + "during a subsequent run.",
                    MAX_BATCHES_PER_RUN * batchSize
            );
        }

        return totalDeleted;
    }
}
