
package com.commercescale.outbox.service;

import com.commercescale.outbox.dto.OutboxEventClaim;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class OutboxKafkaPublisher {

    private static final Logger log =
            LoggerFactory.getLogger(OutboxKafkaPublisher.class);

    private static final String TOPIC = "commerce.events";
    private static final int BATCH_SIZE = 10;
    private static final Duration LEASE_DURATION = Duration.ofMinutes(3);
    private static final Duration RETRY_DELAY = Duration.ofSeconds(5);
    private static final long SEND_TIMEOUT_SECONDS = 10;

    private final OutboxEventClaimService claimService;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String publisherId;

    public OutboxKafkaPublisher(
            OutboxEventClaimService claimService,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper
    ) {
        this.claimService = claimService;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.publisherId = UUID.randomUUID().toString();
    }

    public void publishPendingEvents() {
        List<OutboxEventClaim> events =
                claimService.claimBatch(publisherId, BATCH_SIZE, LEASE_DURATION);

        for (OutboxEventClaim event : events) {
            publishEvent(event);
        }
    }

    private void publishEvent(OutboxEventClaim event) {
        String messageKey = event.aggregateType() + ":" + event.aggregateId();

        try {
            String envelope = createEventEnvelope(event);

            kafkaTemplate.send(TOPIC, messageKey, envelope)
                    .get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            boolean acknowledged =
                    claimService.acknowledge(event.eventId(), event.claimToken());

            if (acknowledged) {
                log.info("Published outbox event {} of type {}",
                        event.eventId(), event.eventType());
            } else {
                log.warn("Kafka accepted event {}, but its outbox lease "
                        + "could not be acknowledged", event.eventId());
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            recordFailure(event, exception);
        } catch (Exception exception) {
            recordFailure(event, exception);
        }
    }

    private String createEventEnvelope(OutboxEventClaim event) {
        ObjectNode envelope = objectMapper.createObjectNode();

        envelope.put("eventId", event.eventId().toString());
        envelope.put("eventType", event.eventType());
        envelope.put("aggregateType", event.aggregateType());
        envelope.put("aggregateId", event.aggregateId());

        envelope.set("payload", objectMapper.readTree(event.payload()));

        return objectMapper.writeValueAsString(envelope);
    }

    private void recordFailure(OutboxEventClaim event, Exception exception) {
        String error = exception.getMessage() == null
                ? exception.getClass().getSimpleName()
                : exception.getMessage();

        boolean recorded = claimService.recordFailure(
                event.eventId(), event.claimToken(), error, RETRY_DELAY);

        log.error("Failed to publish outbox event {}. Retry recorded: {}",
                event.eventId(), recorded, exception);
    }
}
