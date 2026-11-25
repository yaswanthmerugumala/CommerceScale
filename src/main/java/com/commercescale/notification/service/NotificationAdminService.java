
package com.commercescale.notification.service;

import com.commercescale.identity.dto.CurrentUserResponse;
import com.commercescale.identity.service.CurrentUserService;
import com.commercescale.notification.dto.FailedNotificationResponse;
import com.commercescale.notification.entity.NotificationStatus;
import com.commercescale.notification.repository.NotificationInboxRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class NotificationAdminService {

    private final NotificationInboxRepository notificationInboxRepository;
    private final NotificationClaimService notificationClaimService;
    private final CurrentUserService currentUserService;
    private final JdbcTemplate jdbcTemplate;

    public NotificationAdminService(
            NotificationInboxRepository notificationInboxRepository,
            NotificationClaimService notificationClaimService,
            CurrentUserService currentUserService,
            JdbcTemplate jdbcTemplate
    ) {
        this.notificationInboxRepository = notificationInboxRepository;
        this.notificationClaimService = notificationClaimService;
        this.currentUserService = currentUserService;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public Page<FailedNotificationResponse> getFailedNotifications(
            int page,
            int size
    ) {
        if (page < 0) {
            throw new IllegalArgumentException("Page must not be negative");
        }

        if (size < 1 || size > 100) {
            throw new IllegalArgumentException(
                    "Page size must be between 1 and 100"
            );
        }

        return notificationInboxRepository
                .findByStatusOrderByReceivedAtDesc(
                        NotificationStatus.FAILED,
                        PageRequest.of(
                                page,
                                size,
                                Sort.by(Sort.Direction.DESC, "receivedAt")
                        )
                )
                .map(notification -> new FailedNotificationResponse(
                        notification.getEventId(),
                        notification.getEventType(),
                        notification.getAggregateType(),
                        notification.getAggregateId(),
                        notification.getAttempts(),
                        notification.getLastError(),
                        notification.getReceivedAt()
                ));
    }

    @Transactional
    public boolean retryFailedNotification(
            UUID eventId,
            Authentication authentication
    ) {
        CurrentUserResponse currentUser =
                currentUserService.getCurrentUser(authentication);

        boolean retried =
                notificationClaimService.retryFailedNotification(eventId);

        if (!retried) {
            return false;
        }

        jdbcTemplate.update("""
                INSERT INTO notification_retry_audit (
                    event_id,
                    retried_by_user_id,
                    retried_by_email
                )
                VALUES (?, ?, ?)
                """,
                eventId,
                currentUser.id(),
                currentUser.email()
        );

        return true;
    }
}
