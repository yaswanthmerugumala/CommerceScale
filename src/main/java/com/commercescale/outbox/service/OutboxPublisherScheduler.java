
package com.commercescale.outbox.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(
        name = "app.outbox.publisher.enabled",
        havingValue = "true"
)
public class OutboxPublisherScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(OutboxPublisherScheduler.class);

    private final OutboxKafkaPublisher publisher;

    public OutboxPublisherScheduler(OutboxKafkaPublisher publisher) {
        this.publisher = publisher;
    }

    @Scheduled(
            fixedDelayString = "${app.outbox.publisher.interval-ms:5000}"
    )
    public void publishPendingEvents() {
        try {
            publisher.publishPendingEvents();
        } catch (Exception exception) {
            log.error("Outbox publishing cycle failed", exception);
        }
    }
}
