
package com.commercescale.notification.service;

import java.util.UUID;

public interface EmailSender {

    boolean send(
            UUID eventId,
            String recipient,
            String subject,
            String message
    );
}
