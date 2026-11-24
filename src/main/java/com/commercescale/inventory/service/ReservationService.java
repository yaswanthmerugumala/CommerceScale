
package com.commercescale.inventory.service;

import com.commercescale.inventory.config.ReservationProperties;
import com.commercescale.inventory.dto.ReservationResponse;
import com.commercescale.inventory.entity.Inventory;
import com.commercescale.inventory.entity.Reservation;
import com.commercescale.inventory.repository.InventoryRepository;
import com.commercescale.inventory.repository.ReservationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ReservationService {

    private final InventoryRepository inventoryRepository;
    private final ReservationRepository reservationRepository;
    private final ReservationProperties reservationProperties;

    public ReservationService(
            InventoryRepository inventoryRepository,
            ReservationRepository reservationRepository,
            ReservationProperties reservationProperties
    ) {
        this.inventoryRepository = inventoryRepository;
        this.reservationRepository = reservationRepository;
        this.reservationProperties = reservationProperties;
    }

    @Transactional
    public ReservationResponse reserve(Long productId, int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException(
                    "Reservation quantity must be positive"
            );
        }

        Inventory inventory = inventoryRepository
                .findByProductIdForUpdate(productId)
                .orElseThrow(
                        () -> new InventoryProductNotFoundException(productId)
                );

        inventory.reserve(quantity);

        Instant expiresAt = Instant.now().plus(
                reservationProperties.getReservationTtlMinutes(),
                ChronoUnit.MINUTES
        );

        Reservation reservation = new Reservation(
                inventory,
                quantity,
                expiresAt
        );

        Reservation savedReservation =
                reservationRepository.save(reservation);

        return toResponse(savedReservation);
    }

    @Transactional
    public ReservationResponse release(Long reservationId) {
        Long inventoryId = reservationRepository
                .findInventoryIdByReservationId(reservationId)
                .orElseThrow(
                        () -> new IllegalArgumentException(
                                "Reservation not found: " + reservationId
                        )
                );

        Inventory inventory = inventoryRepository
                .findByIdForUpdate(inventoryId)
                .orElseThrow(
                        () -> new IllegalStateException(
                                "Inventory not found: " + inventoryId
                        )
                );

        Reservation reservation = reservationRepository
                .findByIdForUpdate(reservationId)
                .orElseThrow(
                        () -> new IllegalArgumentException(
                                "Reservation not found: " + reservationId
                        )
                );

        if (expireIfOverdue(reservation, inventory)) {
            return toResponse(reservation);
        }

        try {
            reservation.release();
        } catch (IllegalStateException exception) {
            throw new InvalidReservationStateException(
                    exception.getMessage()
            );
        }

        inventory.release(reservation.getQuantity());

        return toResponse(reservation);
    }

    @Transactional
    public ReservationResponse fulfill(Long reservationId) {
        Long inventoryId = reservationRepository
                .findInventoryIdByReservationId(reservationId)
                .orElseThrow(
                        () -> new IllegalArgumentException(
                                "Reservation not found: " + reservationId
                        )
                );

        Inventory inventory = inventoryRepository
                .findByIdForUpdate(inventoryId)
                .orElseThrow(
                        () -> new IllegalStateException(
                                "Inventory not found: " + inventoryId
                        )
                );

        Reservation reservation = reservationRepository
                .findByIdForUpdate(reservationId)
                .orElseThrow(
                        () -> new IllegalArgumentException(
                                "Reservation not found: " + reservationId
                        )
                );

        if (expireIfOverdue(reservation, inventory)) {
            return toResponse(reservation);
        }

        try {
            reservation.fulfill();
        } catch (IllegalStateException exception) {
            throw new InvalidReservationStateException(
                    exception.getMessage()
            );
        }

        inventory.fulfill(reservation.getQuantity());

        return toResponse(reservation);
    }

    @Transactional
    public void releaseAll(List<Long> reservationIds) {
        if (reservationIds == null || reservationIds.isEmpty()) {
            throw new IllegalArgumentException(
                    "At least one reservation is required"
            );
        }

        if (reservationIds.stream().anyMatch(id -> id == null)) {
            throw new IllegalArgumentException(
                    "Reservation IDs cannot contain null values"
            );
        }

        Set<Long> requestedIds = new HashSet<>(reservationIds);

        if (requestedIds.size() != reservationIds.size()) {
            throw new IllegalArgumentException(
                    "Duplicate reservation IDs are not allowed"
            );
        }

        List<Long> inventoryIds = reservationRepository
                .findInventoryIdsByReservationIds(reservationIds)
                .stream()
                .distinct()
                .sorted()
                .toList();

        if (inventoryIds.isEmpty()) {
            throw new IllegalArgumentException(
                    "No inventories found for the supplied reservations"
            );
        }

        List<Inventory> lockedInventories =
                inventoryRepository.findAllByIdsForUpdate(inventoryIds);

        if (lockedInventories.size() != inventoryIds.size()) {
            throw new IllegalStateException(
                    "One or more inventory records could not be locked"
            );
        }

        Map<Long, Inventory> inventoryById = new HashMap<>();

        for (Inventory inventory : lockedInventories) {
            inventoryById.put(inventory.getId(), inventory);
        }

        List<Reservation> reservations =
                reservationRepository.findAllByIdsForUpdate(reservationIds);

        if (reservations.size() != reservationIds.size()) {
            throw new IllegalArgumentException(
                    "One or more reservations could not be found"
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
                    "Retrieved reservations do not match requested IDs"
            );
        }

        Instant now = Instant.now();

        for (Reservation reservation : reservations) {
            if (reservation.getStatus() == Reservation.Status.FULFILLED) {
                throw new IllegalStateException(
                        "Cannot release an already fulfilled reservation: "
                                + reservation.getId()
                );
            }

            if (reservation.getStatus() != Reservation.Status.ACTIVE) {
                continue;
            }

            Inventory inventory = inventoryById.get(
                    reservation.getInventory().getId()
            );

            if (reservation.getExpiresAt().isAfter(now)) {
                reservation.release();
            } else {
                reservation.expire();
            }

            inventory.release(reservation.getQuantity());
        }
    }

    @Transactional
    public boolean fulfillAll(List<Long> reservationIds) {
        if (reservationIds == null || reservationIds.isEmpty()) {
            throw new IllegalArgumentException(
                    "At least one reservation is required"
            );
        }

        if (reservationIds.stream().anyMatch(id -> id == null)) {
            throw new IllegalArgumentException(
                    "Reservation IDs cannot contain null values"
            );
        }

        Set<Long> requestedIds = new HashSet<>(reservationIds);

        if (requestedIds.size() != reservationIds.size()) {
            throw new IllegalArgumentException(
                    "Duplicate reservation IDs are not allowed"
            );
        }

        List<Long> inventoryIds = reservationRepository
                .findInventoryIdsByReservationIds(reservationIds)
                .stream()
                .distinct()
                .sorted()
                .toList();

        if (inventoryIds.isEmpty()) {
            throw new IllegalArgumentException(
                    "No inventories found for the supplied reservations"
            );
        }

        List<Inventory> lockedInventories =
                inventoryRepository.findAllByIdsForUpdate(inventoryIds);

        if (lockedInventories.size() != inventoryIds.size()) {
            throw new IllegalStateException(
                    "One or more inventory records could not be locked"
            );
        }

        Map<Long, Inventory> inventoryById = new HashMap<>();

        for (Inventory inventory : lockedInventories) {
            inventoryById.put(inventory.getId(), inventory);
        }

        List<Reservation> reservations =
                reservationRepository.findAllByIdsForUpdate(reservationIds);

        if (reservations.size() != reservationIds.size()) {
            throw new IllegalArgumentException(
                    "One or more reservations could not be found"
            );
        }

        Set<Long> foundReservationIds = new HashSet<>();

        for (Reservation reservation : reservations) {
            foundReservationIds.add(reservation.getId());

            if (!inventoryById.containsKey(
                    reservation.getInventory().getId()
            )) {
                throw new IllegalStateException(
                        "Inventory lock missing for reservation: "
                                + reservation.getId()
                );
            }
        }

        if (!foundReservationIds.equals(requestedIds)) {
            throw new IllegalStateException(
                    "The retrieved reservations do not match the requested IDs"
            );
        }

        Instant now = Instant.now();

        boolean allReservationsValid = reservations.stream().allMatch(
                reservation ->
                        reservation.getStatus() == Reservation.Status.ACTIVE
                                && reservation.getExpiresAt().isAfter(now)
        );

        if (!allReservationsValid) {
            for (Reservation reservation : reservations) {
                if (reservation.getStatus() != Reservation.Status.ACTIVE) {
                    continue;
                }

                Inventory inventory = inventoryById.get(
                        reservation.getInventory().getId()
                );

                if (reservation.getExpiresAt().isAfter(now)) {
                    reservation.release();
                } else {
                    reservation.expire();
                }

                inventory.release(reservation.getQuantity());
            }

            return false;
        }

        for (Reservation reservation : reservations) {
            Inventory inventory = inventoryById.get(
                    reservation.getInventory().getId()
            );

            reservation.fulfill();
            inventory.fulfill(reservation.getQuantity());
        }

        return true;
    }

    private boolean expireIfOverdue(
            Reservation reservation,
            Inventory inventory
    ) {
        if (reservation.getStatus() != Reservation.Status.ACTIVE) {
            return false;
        }

        if (reservation.getExpiresAt().isAfter(Instant.now())) {
            return false;
        }

        reservation.expire();
        inventory.release(reservation.getQuantity());

        return true;
    }

    private ReservationResponse toResponse(Reservation reservation) {
        Inventory inventory = reservation.getInventory();

        return new ReservationResponse(
                reservation.getId(),
                inventory.getProduct().getId(),
                inventory.getProduct().getName(),
                inventory.getProduct().getSku(),
                reservation.getQuantity(),
                reservation.getStatus(),
                reservation.getCreatedAt(),
                reservation.getExpiresAt()
        );
    }
}
