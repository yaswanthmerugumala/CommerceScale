
package com.commercescale.notification.controller;

import com.commercescale.notification.dto.FailedNotificationResponse;
import com.commercescale.notification.service.NotificationAdminService;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/notifications")
public class NotificationAdminController {

    private final NotificationAdminService notificationAdminService;

    public NotificationAdminController(
            NotificationAdminService notificationAdminService
    ) {
        this.notificationAdminService = notificationAdminService;
    }

    @GetMapping("/failed")
    public Page<FailedNotificationResponse> getFailedNotifications(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return notificationAdminService.getFailedNotifications(page, size);
    }

    @PostMapping("/{eventId}/retry")
    public ResponseEntity<Map<String, String>> retryFailedNotification(
            @PathVariable UUID eventId,
            Authentication authentication
    ) {
        boolean retried =
                notificationAdminService.retryFailedNotification(
                        eventId,
                        authentication
                );

        if (!retried) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of(
                            "message",
                            "Notification does not exist or is not in FAILED status"
                    ));
        }

        return ResponseEntity.ok(Map.of(
                "message",
                "Notification queued for retry"
        ));
    }
}
