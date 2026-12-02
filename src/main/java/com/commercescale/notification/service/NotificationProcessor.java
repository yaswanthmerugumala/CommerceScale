
package com.commercescale.notification.service;

import com.commercescale.notification.dto.NotificationClaim;
import com.commercescale.notification.entity.NotificationInbox;
import com.commercescale.notification.entity.NotificationStatus;
import com.commercescale.notification.repository.NotificationInboxRepository;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.time.Duration;

@Service
public class NotificationProcessor {

    private static final int MAX_ATTEMPTS = 5;
    private static final long INITIAL_RETRY_SECONDS = 5;
    private static final long MAX_RETRY_SECONDS = 300;

    private final NotificationInboxRepository inboxRepository;
    private final NotificationClaimService claimService;
    private final EmailProvider emailProvider;

    public NotificationProcessor(
            NotificationInboxRepository inboxRepository,
            NotificationClaimService claimService,
            EmailProvider emailProvider
    ) {
        this.inboxRepository = inboxRepository;
        this.claimService = claimService;
        this.emailProvider = emailProvider;
    }

    public void processClaim(NotificationClaim claim) {
        NotificationInbox inbox = inboxRepository.findByEventId(claim.eventId())
                .orElseThrow(() ->
                        new IllegalArgumentException("Notification event not found"));

        if (inbox.getStatus() != NotificationStatus.PROCESSING
                || !claim.claimToken().equals(inbox.getClaimToken())
                || !claimService.isClaimValid(
                claim.eventId(),
                claim.claimToken()
        )) {
            return;
        }

        try {
            processNotification(inbox);

            boolean acknowledged = claimService.acknowledge(
                    claim.eventId(),
                    claim.claimToken()
            );

            if (!acknowledged) {
                throw new IllegalStateException(
                        "Notification lease expired before acknowledgement"
                );
            }

        } catch (Exception exception) {
            String error = exception.getMessage() == null
                    ? exception.getClass().getSimpleName()
                    : exception.getMessage();

            long retrySeconds = Math.min(
                    MAX_RETRY_SECONDS,
                    INITIAL_RETRY_SECONDS * (1L << Math.min(inbox.getAttempts(), 6))
            );

            claimService.recordFailure(
                    claim.eventId(),
                    claim.claimToken(),
                    error,
                    Duration.ofSeconds(retrySeconds),
                    MAX_ATTEMPTS
            );
        }
    }

    private void processNotification(NotificationInbox inbox) {
        JsonNode payload = inbox.getPayload();

        String recipient = requiredText(payload, "email");
        String orderId = requiredText(payload, "orderId");

        switch (inbox.getEventType()) {
            case "ORDER_CREATED" ->
                    emailProvider.send(
                            inbox.getEventId(),
                            recipient,
                            "Order received",
                            "Your order " + orderId + " has been received."
                    );

            case "PAYMENT_SUCCEEDED" ->
                    emailProvider.send(
                            inbox.getEventId(),
                            recipient,
                            "Payment successful",
                            "Payment for order " + orderId + " was successful."
                    );

            case "PAYMENT_FAILED" ->
                    emailProvider.send(
                            inbox.getEventId(),
                            recipient,
                            "Payment failed",
                            "Payment for order " + orderId + " failed."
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
