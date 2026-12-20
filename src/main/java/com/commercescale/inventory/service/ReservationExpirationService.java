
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

        if (expiredReservationIds.isEmpty()) {
            return 0;
        }

        Set<Long> requestedIds = new HashSet<>(expiredReservationIds);

        // Find the inventory IDs associated with the reservations.
        List<Long> inventoryIds =
                reservationRepository.findInventoryIdsByReservationIds(
                                expiredReservationIds
                        ).stream()
                        .distinct()
                        .sorted()
                        .toList();

        if (inventoryIds.isEmpty()) {
            return 0;
        }

        // Always lock inventory rows first, in ascending ID order.
        List<Inventory> lockedInventories =
                inventoryRepository.findAllByIdsForUpdate(inventoryIds);

        if (lockedInventories.size() != inventoryIds.size()) {
            throw new IllegalStateException(
                    "Unable to lock all inventory records for expired reservations"
            );
        }

        Map<Long, Inventory> inventoryById = new HashMap<>();

        for (Inventory inventory : lockedInventories) {
            inventoryById.put(inventory.getId(), inventory);
        }

        // Lock reservation rows only after inventory rows.
        List<Reservation> reservations =
                reservationRepository.findAllByIdsForUpdate(
                        expiredReservationIds
                );

        if (reservations.size() != requestedIds.size()) {
            throw new IllegalStateException(
                    "Unable to retrieve all reservations selected for expiration"
            );
        }

        Set<Long> foundIds = new HashSet<>();

        for (Reservation reservation : reservations) {

            foundIds.add(reservation.getId());

            if (!inventoryById.containsKey(
                    reservation.getInventory().getId()
            )) {
                throw new IllegalStateException(
                        "Inventory lock missing for reservation: "
                                + reservation.getId()
                );
            }
        }

        if (!foundIds.equals(requestedIds)) {
            throw new IllegalStateException(
                    "Retrieved reservations do not match selected reservation IDs"
            );
        }

        int expiredCount = 0;

        // Recheck status and expiration after acquiring locks.
        for (Reservation reservation : reservations) {

            if (reservation.getStatus() != Reservation.Status.ACTIVE) {
                continue;
            }

            if (reservation.getExpiresAt().isAfter(currentTime)) {
                continue;
            }

            Inventory inventory = inventoryById.get(
                    reservation.getInventory().getId()
            );

            reservation.expire();
            inventory.release(reservation.getQuantity());

            expiredCount++;
        }

        return expiredCount;
    }
}
