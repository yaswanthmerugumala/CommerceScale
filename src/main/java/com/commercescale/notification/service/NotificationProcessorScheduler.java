
package com.commercescale.notification.service;

import com.commercescale.notification.dto.NotificationClaim;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Component
@EnableScheduling
@ConditionalOnProperty(
        name = "app.notification.processor.enabled",
        havingValue = "true"
)
public class NotificationProcessorScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(NotificationProcessorScheduler.class);

    private static final int BATCH_SIZE = 10;
    private static final Duration LEASE_DURATION = Duration.ofMinutes(3);

    private final NotificationClaimService claimService;
    private final NotificationProcessor processor;
    private final String workerId = UUID.randomUUID().toString();

    public NotificationProcessorScheduler(
            NotificationClaimService claimService,
            NotificationProcessor processor
    ) {
        this.claimService = claimService;
        this.processor = processor;
    }

    @Scheduled(
            fixedDelayString = "${app.notification.processor.interval-ms:5000}"
    )
    public void processPendingNotifications() {
        try {
            List<NotificationClaim> claims = claimService.claimBatch(
                    workerId,
                    BATCH_SIZE,
                    LEASE_DURATION
            );

            for (NotificationClaim claim : claims) {
                try {
                    processor.processClaim(claim);
                } catch (Exception exception) {
                    log.error(
                            "Failed to process notification event {}",
                            claim.eventId(),
                            exception
                    );
                }
            }
        } catch (Exception exception) {
            log.error("Notification processing cycle failed", exception);
        }
    }
}
