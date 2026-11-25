
package com.commercescale.notification.dto;

import java.time.Instant;
import java.util.UUID;

public record FailedNotificationResponse(
        UUID eventId,
        String eventType,
        String aggregateType,
        Long aggregateId,
        int attempts,
        String lastError,
        Instant receivedAt
) {
}
