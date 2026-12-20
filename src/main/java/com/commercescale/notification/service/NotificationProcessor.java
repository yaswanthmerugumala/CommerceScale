
package com.commercescale.notification.service;

import com.commercescale.notification.dto.NotificationClaim;
import com.commercescale.notification.entity.NotificationInbox;
import com.commercescale.notification.entity.NotificationStatus;
import com.commercescale.notification.repository.NotificationInboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.time.Duration;

@Service
public class NotificationProcessor {

    private static final Logger log =
            LoggerFactory.getLogger(NotificationProcessor.class);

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

        // Only delivery errors should be recorded as notification failures.
        try {
            processNotification(inbox);
        } catch (Exception exception) {
            recordProcessingFailure(claim, inbox, exception);
            return;
        }

        // A failed acknowledgement is not a delivery failure.
        // The lease may have expired or another worker may have reclaimed it.
        try {
            boolean acknowledged = claimService.acknowledge(
                    claim.eventId(),
                    claim.claimToken()
            );

            if (!acknowledged) {
                log.warn(
                        "Notification was processed but acknowledgement was rejected. " +
                                "eventId={}",
                        claim.eventId()
                );
            }
        } catch (Exception exception) {
            log.error(
                    "Notification was processed but acknowledgement failed. " +
                            "eventId={}",
                    claim.eventId(),
                    exception
            );
        }
    }

    private void recordProcessingFailure(
            NotificationClaim claim,
            NotificationInbox inbox,
            Exception exception
    ) {
        String error = exception.getMessage() == null
                ? exception.getClass().getSimpleName()
                : exception.getMessage();

        long exponent = Math.min(inbox.getAttempts(), 6);

        long retrySeconds = Math.min(
                MAX_RETRY_SECONDS,
                INITIAL_RETRY_SECONDS * (1L << exponent)
        );

        try {
            boolean recorded = claimService.recordFailure(
                    claim.eventId(),
                    claim.claimToken(),
                    error,
                    Duration.ofSeconds(retrySeconds),
                    MAX_ATTEMPTS
            );

            if (!recorded) {
                log.warn(
                        "Could not record notification failure because claim is no longer valid. " +
                                "eventId={}",
                        claim.eventId()
                );
            }
        } catch (Exception failureException) {
            log.error(
                    "Failed to record notification processing failure. eventId={}",
                    claim.eventId(),
                    failureException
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
                    "Unsupported notification event type: " +
                            inbox.getEventType()
            );
        }
    }

    private String requiredText(JsonNode payload, String field) {
        if (payload == null || !payload.isObject()) {
            throw new IllegalArgumentException(
                    "Notification payload must be a JSON object"
            );
        }

        JsonNode value = payload.get(field);

        if (value == null || !value.isString() || value.asString().isBlank()) {
            throw new IllegalArgumentException(
                    "Required event payload field is missing or invalid: " + field
            );
        }

        return value.asString();
    }
}
