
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
