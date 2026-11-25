
package com.commercescale.notification.dto;

import tools.jackson.databind.JsonNode;

import java.util.UUID;

public record CommerceEvent(
        UUID eventId,
        String eventType,
        String aggregateType,
        Long aggregateId,
        JsonNode payload
) {
}
