
package com.commercescale.notification.service;

import com.commercescale.notification.entity.NotificationInbox;
import com.commercescale.notification.entity.NotificationStatus;
import com.commercescale.notification.repository.NotificationInboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.Instant;

@Service
public class NotificationProcessor {

    private final NotificationInboxRepository inboxRepository;
    private final EmailProvider emailProvider;

    public NotificationProcessor(
            NotificationInboxRepository inboxRepository,
            EmailProvider emailProvider
    ) {
        this.inboxRepository = inboxRepository;
        this.emailProvider = emailProvider;
    }

    @Transactional
    public void processEvent(java.util.UUID eventId) {
        NotificationInbox inbox = inboxRepository.findByEventId(eventId)
                .orElseThrow(() ->
                        new IllegalArgumentException("Notification event not found"));

        if (inbox.getStatus() == NotificationStatus.PROCESSED) {
            return;
        }

        try {
            processNotification(inbox);
            inbox.markProcessed();
        } catch (Exception exception) {
            String error = exception.getMessage() == null
                    ? exception.getClass().getSimpleName()
                    : exception.getMessage();

            inbox.recordFailure(error);
        }
    }

    private void processNotification(NotificationInbox inbox) {
        JsonNode payload = inbox.getPayload();

        String recipient = requiredText(payload, "email");

        switch (inbox.getEventType()) {
            case "ORDER_CREATED" ->
                    emailProvider.send(
                            recipient,
                            "Order received",
                            "Your order " + requiredText(payload, "orderId")
                                    + " has been received."
                    );

            case "PAYMENT_SUCCEEDED" ->
                    emailProvider.send(
                            recipient,
                            "Payment successful",
                            "Payment for order "
                                    + requiredText(payload, "orderId")
                                    + " was successful."
                    );

            case "PAYMENT_FAILED" ->
                    emailProvider.send(
                            recipient,
                            "Payment failed",
                            "Payment for order "
                                    + requiredText(payload, "orderId")
                                    + " failed."
                    );

            default -> throw new IllegalArgumentException(
                    "Unsupported notification event type: "
                            + inbox.getEventType()
            );
        }
    }

    private String requiredText(JsonNode payload, String field) {
        JsonNode value = payload.get(field);

        if (value == null || value.isNull() || value.asString().isBlank()) {
            throw new IllegalArgumentException(
                    "Required event payload field is missing: " + field
            );
        }

        return value.asString();
    }
}
