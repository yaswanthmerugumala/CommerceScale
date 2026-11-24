
package com.commercescale.inventory.service;

import com.commercescale.inventory.entity.Inventory;
import com.commercescale.inventory.entity.Reservation;
import com.commercescale.inventory.repository.InventoryRepository;
import com.commercescale.inventory.repository.ReservationRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
public class ReservationExpirationService {

    private static final int BATCH_SIZE = 100;

    private final InventoryRepository inventoryRepository;
    private final ReservationRepository reservationRepository;

    public ReservationExpirationService(
            InventoryRepository inventoryRepository,
            ReservationRepository reservationRepository
    ) {
        this.inventoryRepository = inventoryRepository;
        this.reservationRepository = reservationRepository;
    }

    @Scheduled(fixedDelay = 30000)
    @Transactional
    public int expireOverdueReservations() {
        Instant currentTime = Instant.now();

        List<Long> expiredReservationIds =
                reservationRepository.findExpiredReservationIds(
                        Reservation.Status.ACTIVE,
                        currentTime,
                        PageRequest.of(0, BATCH_SIZE)
                );

        int expiredCount = 0;

        for (Long reservationId : expiredReservationIds) {
            if (expireReservation(reservationId, currentTime)) {
                expiredCount++;
            }
        }

        return expiredCount;
    }

    private boolean expireReservation(
            Long reservationId,
            Instant currentTime
    ) {
        Long inventoryId = reservationRepository
                .findInventoryIdByReservationId(reservationId)
                .orElse(null);

        if (inventoryId == null) {
            return false;
        }

        Inventory inventory = inventoryRepository
                .findByIdForUpdate(inventoryId)
                .orElse(null);

        if (inventory == null) {
            return false;
        }

        Reservation reservation = reservationRepository
                .findByIdForUpdate(reservationId)
                .orElse(null);

        if (reservation == null) {
            return false;
        }

        if (reservation.getStatus() != Reservation.Status.ACTIVE) {
            return false;
        }

        if (reservation.getExpiresAt().isAfter(currentTime)) {
            return false;
        }

        reservation.expire();
        inventory.release(reservation.getQuantity());

        return true;
    }
}
