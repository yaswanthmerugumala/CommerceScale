
package com.commercescale.notification.repository;

import com.commercescale.notification.entity.NotificationInbox;
import com.commercescale.notification.entity.NotificationStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface NotificationInboxRepository
        extends JpaRepository<NotificationInbox, Long> {

    Optional<NotificationInbox> findByEventId(UUID eventId);

    boolean existsByEventId(UUID eventId);

    Page<NotificationInbox> findByStatusOrderByReceivedAtDesc(
            NotificationStatus status,
            Pageable pageable
    );
}
