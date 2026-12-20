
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
                claimService.claimBatch(
                        publisherId,
                        BATCH_SIZE,
                        LEASE_DURATION
                );

        for (OutboxEventClaim event : events) {

            if (Thread.currentThread().isInterrupted()) {
                log.warn(
                        "Outbox publishing interrupted. Remaining events "
                                + "will be reclaimed after their leases expire."
                );
                return;
            }

            try {
                publishEvent(event);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();

                recordFailureSafely(event, exception);

                log.warn(
                        "Outbox publishing interrupted while processing event {}",
                        event.eventId()
                );

                return;
            } catch (Exception exception) {
                log.error(
                        "Unexpected error processing outbox event {}",
                        event.eventId(),
                        exception
                );

                recordFailureSafely(event, exception);
            }
        }
    }

    private void publishEvent(OutboxEventClaim event)
            throws Exception {

        String messageKey =
                event.aggregateType() + ":" + event.aggregateId();

        String envelope = createEventEnvelope(event);

        kafkaTemplate.send(TOPIC, messageKey, envelope)
                .get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);

        boolean acknowledged =
                claimService.acknowledge(
                        event.eventId(),
                        event.claimToken()
                );

        if (acknowledged) {
            log.info(
                    "Published outbox event {} of type {}",
                    event.eventId(),
                    event.eventType()
            );
        } else {
            log.warn(
                    "Kafka accepted event {}, but its outbox lease "
                            + "could not be acknowledged. Duplicate delivery "
                            + "may occur.",
                    event.eventId()
            );
        }
    }

    private String createEventEnvelope(OutboxEventClaim event) {
        ObjectNode envelope = objectMapper.createObjectNode();

        envelope.put("eventId", event.eventId().toString());
        envelope.put("eventType", event.eventType());
        envelope.put("aggregateType", event.aggregateType());
        envelope.put("aggregateId", event.aggregateId());

        envelope.set(
                "payload",
                objectMapper.readTree(event.payload())
        );

        return objectMapper.writeValueAsString(envelope);
    }

    private void recordFailureSafely(
            OutboxEventClaim event,
            Exception exception
    ) {
        String error = exception.getMessage() == null
                ? exception.getClass().getSimpleName()
                : exception.getMessage();

        try {
            boolean recorded = claimService.recordFailure(
                    event.eventId(),
                    event.claimToken(),
                    error,
                    RETRY_DELAY
            );

            if (recorded) {
                log.error(
                        "Failed to publish outbox event {}. Retry scheduled.",
                        event.eventId(),
                        exception
                );
            } else {
                log.warn(
                        "Could not record failure for event {} because "
                                + "its claim is no longer valid.",
                        event.eventId()
                );
            }
        } catch (Exception recordingException) {
            log.error(
                    "Failed to record publishing failure for event {}. "
                            + "It will become eligible for reclaim after "
                            + "its lease expires.",
                    event.eventId(),
                    recordingException
            );
        }
    }
}
