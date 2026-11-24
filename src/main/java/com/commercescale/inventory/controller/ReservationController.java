
package com.commercescale.inventory.controller;

import com.commercescale.inventory.dto.ReservationResponse;
import com.commercescale.inventory.dto.ReserveInventoryRequest;
import com.commercescale.inventory.entity.Reservation;
import com.commercescale.inventory.service.ReservationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/inventory")
public class ReservationController {

    private final ReservationService reservationService;

    public ReservationController(ReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @PostMapping("/products/{productId}/reservations")
    public ResponseEntity<ReservationResponse> reserve(
            @PathVariable Long productId,
            @Valid @RequestBody ReserveInventoryRequest request
    ) {
        ReservationResponse response = reservationService.reserve(
                productId,
                request.quantity()
        );

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/reservations/{reservationId}/release")
    public ResponseEntity<ReservationResponse> release(
            @PathVariable Long reservationId
    ) {
        ReservationResponse response =
                reservationService.release(reservationId);

        return reservationResponse(response);
    }

    @PostMapping("/reservations/{reservationId}/fulfill")
    public ResponseEntity<ReservationResponse> fulfill(
            @PathVariable Long reservationId
    ) {
        ReservationResponse response =
                reservationService.fulfill(reservationId);

        return reservationResponse(response);
    }

    private ResponseEntity<ReservationResponse> reservationResponse(
            ReservationResponse response
    ) {
        if (response.status() == Reservation.Status.EXPIRED) {
            return ResponseEntity
                    .status(HttpStatus.CONFLICT)
                    .body(response);
        }

        return ResponseEntity.ok(response);
    }
}
