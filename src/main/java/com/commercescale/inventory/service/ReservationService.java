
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

        if (productId == null || productId <= 0) {
            throw new IllegalArgumentException(
                    "Product ID must be positive"
            );
        }

        if (quantity <= 0) {
            throw new IllegalArgumentException(
                    "Reservation quantity must be positive"
            );
        }

        long ttlMinutes =
                reservationProperties.getReservationTtlMinutes();

        if (ttlMinutes <= 0) {
            throw new IllegalStateException(
                    "Reservation TTL must be positive"
            );
        }

        Inventory inventory = inventoryRepository
                .findByProductIdForUpdate(productId)
                .orElseThrow(
                        () -> new InventoryProductNotFoundException(productId)
                );

        inventory.reserve(quantity);

        Instant expiresAt = Instant.now().plus(
                ttlMinutes,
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

        validateReservationId(reservationId);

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

        validateReservationId(reservationId);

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

        validateReservationIds(reservationIds);

        Set<Long> requestedIds = new HashSet<>(reservationIds);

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

        validateRetrievedReservations(
                reservations,
                requestedIds,
                inventoryById
        );

        Instant now = Instant.now();

        for (Reservation reservation : reservations) {

            if (reservation.getStatus() == Reservation.Status.FULFILLED) {
                throw new IllegalStateException(
                        "Cannot release an already fulfilled reservation: "
                                + reservation.getId()
                );
            }

            // Payment-pending reservations must not be released here.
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

        validateReservationIds(reservationIds);

        Set<Long> requestedIds = new HashSet<>(reservationIds);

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

        validateRetrievedReservations(
                reservations,
                requestedIds,
                inventoryById
        );

        boolean alreadyFulfilled = reservations.stream()
                .anyMatch(reservation ->
                        reservation.getStatus() == Reservation.Status.FULFILLED
                );

        if (alreadyFulfilled) {
            throw new IllegalStateException(
                    "Cannot fulfill an order containing an already fulfilled reservation"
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

    // Protect all reservations before contacting the payment provider.
    @Transactional
    public boolean protectAllForPayment(List<Long> reservationIds) {

        LockedReservations locked = lockReservations(reservationIds);

        Instant now = Instant.now();

        boolean allValid = locked.reservations().stream().allMatch(
                reservation ->
                        reservation.getStatus() == Reservation.Status.ACTIVE
                                && reservation.getExpiresAt().isAfter(now)
        );

        if (!allValid) {
            return false;
        }

        // Validate everything before changing any reservation.
        for (Reservation reservation : locked.reservations()) {
            reservation.markPaymentPending();
        }

        return true;
    }

    // Release protected reservations after a definite payment decline.
    @Transactional
    public void releasePaymentReservations(List<Long> reservationIds) {

        LockedReservations locked = lockReservations(reservationIds);

        for (Reservation reservation : locked.reservations()) {
            if (reservation.getStatus()
                    != Reservation.Status.PAYMENT_PENDING) {
                throw new IllegalStateException(
                        "Reservation is not payment pending: "
                                + reservation.getId()
                );
            }
        }

        for (Reservation reservation : locked.reservations()) {

            Inventory inventory = locked.inventoryById().get(
                    reservation.getInventory().getId()
            );

            reservation.releaseAfterPaymentFailure();
            inventory.release(reservation.getQuantity());
        }
    }

    // Fulfill protected reservations after confirmed payment approval.
    @Transactional
    public boolean fulfillPaymentReservations(List<Long> reservationIds) {

        LockedReservations locked = lockReservations(reservationIds);

        boolean allValid = locked.reservations().stream().allMatch(
                reservation ->
                        reservation.getStatus()
                                == Reservation.Status.PAYMENT_PENDING
        );

        if (!allValid) {
            return false;
        }

        // Original reservation expiry is deliberately not checked here.
        for (Reservation reservation : locked.reservations()) {

            Inventory inventory = locked.inventoryById().get(
                    reservation.getInventory().getId()
            );

            reservation.fulfillAfterPaymentSuccess();
            inventory.fulfill(reservation.getQuantity());
        }

        return true;
    }

    // Shared lock acquisition: inventory first, then reservations.
    private LockedReservations lockReservations(
            List<Long> reservationIds
    ) {

        validateReservationIds(reservationIds);

        Set<Long> requestedIds = new HashSet<>(reservationIds);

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

        validateRetrievedReservations(
                reservations,
                requestedIds,
                inventoryById
        );

        return new LockedReservations(reservations, inventoryById);
    }

    private record LockedReservations(
            List<Reservation> reservations,
            Map<Long, Inventory> inventoryById
    ) {
    }

    private void validateReservationId(Long reservationId) {

        if (reservationId == null || reservationId <= 0) {
            throw new IllegalArgumentException(
                    "Reservation ID must be positive"
            );
        }
    }

    private void validateReservationIds(List<Long> reservationIds) {

        if (reservationIds == null || reservationIds.isEmpty()) {
            throw new IllegalArgumentException(
                    "At least one reservation is required"
            );
        }

        if (reservationIds.stream().anyMatch(
                id -> id == null || id <= 0
        )) {
            throw new IllegalArgumentException(
                    "Reservation IDs must be positive"
            );
        }

        if (new HashSet<>(reservationIds).size() != reservationIds.size()) {
            throw new IllegalArgumentException(
                    "Duplicate reservation IDs are not allowed"
            );
        }
    }

    private void validateRetrievedReservations(
            List<Reservation> reservations,
            Set<Long> requestedIds,
            Map<Long, Inventory> inventoryById
    ) {

        if (reservations.size() != requestedIds.size()) {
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
