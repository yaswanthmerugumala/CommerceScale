
package com.commercescale.inventory.repository;

import com.commercescale.inventory.entity.Reservation;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ReservationRepository extends JpaRepository<Reservation, Long> {

    List<Reservation> findAllByInventoryId(Long inventoryId);

    List<Reservation> findAllByInventoryIdAndStatus(
            Long inventoryId,
            Reservation.Status status
    );

    @Query("""
            SELECT r.inventory.id
            FROM Reservation r
            WHERE r.id = :reservationId
            """)
    Optional<Long> findInventoryIdByReservationId(
            @Param("reservationId") Long reservationId
    );

    @Query("""
            SELECT r.inventory.id
            FROM Reservation r
            WHERE r.id IN :reservationIds
            ORDER BY r.inventory.id ASC
            """)
    List<Long> findInventoryIdsByReservationIds(
            @Param("reservationIds") List<Long> reservationIds
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r
            FROM Reservation r
            WHERE r.id = :reservationId
            """)
    Optional<Reservation> findByIdForUpdate(
            @Param("reservationId") Long reservationId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r
            FROM Reservation r
            WHERE r.id IN :reservationIds
            ORDER BY r.inventory.id ASC, r.id ASC
            """)
    List<Reservation> findAllByIdsForUpdate(
            @Param("reservationIds") List<Long> reservationIds
    );

    @Query("""
            SELECT r.id
            FROM Reservation r
            WHERE r.status = :status
              AND r.expiresAt <= :currentTime
            ORDER BY r.expiresAt ASC
            """)
    List<Long> findExpiredReservationIds(
            @Param("status") Reservation.Status status,
            @Param("currentTime") Instant currentTime,
            Pageable pageable
    );
}
