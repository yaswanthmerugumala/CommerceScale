
package com.commercescale.outbox.dto;

import java.util.UUID;

public record OutboxEventClaim(
        UUID eventId,
        String aggregateType,
        Long aggregateId,
        String eventType,
        String payload,
        UUID claimToken
) {
}
