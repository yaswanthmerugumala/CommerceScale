
package com.commercescale.notification.dto;

import java.util.UUID;

public record NotificationClaim(
        UUID eventId,
        UUID claimToken
) {
}
