
package com.commercescale.notification.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class EmailProvider {

    private static final Logger log =
            LoggerFactory.getLogger(EmailProvider.class);

    public void send(String recipient, String subject, String message) {
        if (recipient == null || recipient.isBlank()) {
            throw new IllegalArgumentException("Email recipient is required");
        }

        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("Email subject is required");
        }

        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("Email message is required");
        }

        log.info(
                """
                ===== SIMULATED EMAIL =====
                To: {}
                Subject: {}
                Message: {}
                ===========================
                """,
                recipient,
                subject,
                message
        );
    }
}
