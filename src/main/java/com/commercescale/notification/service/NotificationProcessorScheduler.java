
package com.commercescale.notification.service;

import com.commercescale.notification.dto.NotificationClaim;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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

    private final NotificationClaimService claimService;
    private final NotificationProcessor processor;
    private final int batchSize;
    private final Duration leaseDuration;
    private final String workerId = UUID.randomUUID().toString();

    public NotificationProcessorScheduler(
            NotificationClaimService claimService,
            NotificationProcessor processor,
            @Value("${app.notification.processor.batch-size:1}")
            int batchSize,
            @Value("${app.notification.processor.lease-duration-ms:180000}")
            long leaseDurationMs
    ) {
        if (batchSize < 1 || batchSize > 1000) {
            throw new IllegalArgumentException(
                    "Notification batch size must be between 1 and 1000"
            );
        }

        if (leaseDurationMs < 1) {
            throw new IllegalArgumentException(
                    "Notification lease duration must be positive"
            );
        }

        this.claimService = claimService;
        this.processor = processor;
        this.batchSize = batchSize;
        this.leaseDuration = Duration.ofMillis(leaseDurationMs);
    }

    @Scheduled(
            fixedDelayString = "${app.notification.processor.interval-ms:5000}"
    )
    public void processPendingNotifications() {
        try {
            List<NotificationClaim> claims = claimService.claimBatch(
                    workerId,
                    batchSize,
                    leaseDuration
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
