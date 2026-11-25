
package com.commercescale.notification.service;

import com.commercescale.notification.dto.CommerceEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class CommerceEventConsumer {

    private static final Logger log =
            LoggerFactory.getLogger(CommerceEventConsumer.class);

    private final ObjectMapper objectMapper;
    private final NotificationService notificationService;

    public CommerceEventConsumer(
            ObjectMapper objectMapper,
            NotificationService notificationService
    ) {
        this.objectMapper = objectMapper;
        this.notificationService = notificationService;
    }

    @KafkaListener(
            topics = "commerce.events",
            groupId = "commercescale-notifications"
    )
    public void consume(String message) {
        try {
            CommerceEvent event =
                    objectMapper.readValue(message, CommerceEvent.class);

            boolean registered = notificationService.registerEvent(event);

            if (registered) {
                log.info(
                        "Registered notification event {} of type {}",
                        event.eventId(),
                        event.eventType()
                );
            } else {
                log.info(
                        "Ignoring duplicate notification event {}",
                        event.eventId()
                );
            }
        } catch (Exception exception) {
            log.error("Failed to consume commerce event", exception);
            throw exception;
        }
    }
}
