
package com.commercescale.identity.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class RefreshTokenCleanupScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(RefreshTokenCleanupScheduler.class);

    private final RefreshTokenCleanupService cleanupService;

    public RefreshTokenCleanupScheduler(
            RefreshTokenCleanupService cleanupService
    ) {
        this.cleanupService = cleanupService;
    }

    @Scheduled(
            cron = "${app.refresh-token.cleanup.cron:0 0 3 * * *}",
            zone = "UTC"
    )
    public void cleanupExpiredTokens() {
        try {
            int deleted = cleanupService.cleanupExpiredTokens();

            log.info(
                    "Scheduled refresh-token cleanup completed. Deleted {} records.",
                    deleted
            );
        } catch (Exception exception) {
            log.error(
                    "Scheduled refresh-token cleanup failed",
                    exception
            );
        }
    }
}
