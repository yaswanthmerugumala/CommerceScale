
package com.commercescale.outbox.service;

import com.commercescale.outbox.entity.OutboxEvent;
import com.commercescale.outbox.repository.OutboxEventRepository;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OutboxEventService {

    private final OutboxEventRepository outboxEventRepository;

    public OutboxEventService(
            OutboxEventRepository outboxEventRepository
    ) {
        this.outboxEventRepository = outboxEventRepository;
    }

    @Transactional
    public OutboxEvent recordEvent(
            String aggregateType,
            Long aggregateId,
            String eventType,
            JsonNode payload
    ) {
        if (aggregateType == null || aggregateType.isBlank()) {
            throw new IllegalArgumentException(
                    "Aggregate type is required"
            );
        }

        if (aggregateId == null || aggregateId <= 0) {
            throw new IllegalArgumentException(
                    "Aggregate ID must be positive"
            );
        }

        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException(
                    "Event type is required"
            );
        }

        if (payload == null || payload.isNull()) {
            throw new IllegalArgumentException(
                    "Event payload is required"
            );
        }

        OutboxEvent event = new OutboxEvent(
                aggregateType,
                aggregateId,
                eventType,
                payload
        );

        return outboxEventRepository.save(event);
    }
}
