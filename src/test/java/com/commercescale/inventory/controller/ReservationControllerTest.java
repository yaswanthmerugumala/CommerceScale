
package com.commercescale.inventory.controller;

import com.commercescale.common.exception.GlobalExceptionHandler;
import com.commercescale.identity.repository.UserRepository;
import com.commercescale.identity.security.LoginRateLimiter;
import com.commercescale.inventory.dto.ReservationResponse;
import com.commercescale.inventory.entity.Reservation;
import com.commercescale.inventory.service.ReservationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ReservationController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler.class)
class ReservationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReservationService reservationService;

    @MockitoBean
    private LoginRateLimiter loginRateLimiter;

    @MockitoBean
    private UserRepository userRepository;

    private ReservationResponse sampleReservation(
            Reservation.Status status
    ) {
        Instant now = Instant.now();

        return new ReservationResponse(
                1L,
                10L,
                "Mechanical Keyboard",
                "KEYBOARD-001",
                2,
                status,
                now,
                now.plusSeconds(900)
        );
    }

    @Test
    void reserveInventoryShouldReturn201() throws Exception {
        when(reservationService.reserve(10L, 2))
                .thenReturn(sampleReservation(Reservation.Status.ACTIVE));

        String request = """
                {
                    "quantity": 2
                }
                """;

        mockMvc.perform(post(
                        "/api/v1/inventory/products/10/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.productId").value(10))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void reserveInventoryShouldReturn400ForZeroQuantity()
            throws Exception {

        String request = """
                {
                    "quantity": 0
                }
                """;

        mockMvc.perform(post(
                        "/api/v1/inventory/products/10/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isBadRequest());

        verify(reservationService, never())
                .reserve(eq(10L), anyInt());
    }

    @Test
    void reserveInventoryShouldReturn400WhenQuantityIsMissing()
            throws Exception {

        String request = "{}";

        mockMvc.perform(post(
                        "/api/v1/inventory/products/10/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isBadRequest());

        verify(reservationService, never())
                .reserve(eq(10L), anyInt());
    }

    @Test
    void releaseReservationShouldReturn200() throws Exception {
        when(reservationService.release(1L))
                .thenReturn(sampleReservation(Reservation.Status.RELEASED));

        mockMvc.perform(post(
                        "/api/v1/inventory/reservations/1/release"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.status").value("RELEASED"));

        verify(reservationService).release(1L);
    }

    @Test
    void releaseExpiredReservationShouldReturn409() throws Exception {
        when(reservationService.release(1L))
                .thenReturn(sampleReservation(Reservation.Status.EXPIRED));

        mockMvc.perform(post(
                        "/api/v1/inventory/reservations/1/release"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.status").value("EXPIRED"));

        verify(reservationService).release(1L);
    }

    @Test
    void fulfillReservationShouldReturn200() throws Exception {
        when(reservationService.fulfill(1L))
                .thenReturn(sampleReservation(Reservation.Status.FULFILLED));

        mockMvc.perform(post(
                        "/api/v1/inventory/reservations/1/fulfill"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.status").value("FULFILLED"));

        verify(reservationService).fulfill(1L);
    }

    @Test
    void fulfillExpiredReservationShouldReturn409() throws Exception {
        when(reservationService.fulfill(1L))
                .thenReturn(sampleReservation(Reservation.Status.EXPIRED));

        mockMvc.perform(post(
                        "/api/v1/inventory/reservations/1/fulfill"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.status").value("EXPIRED"));

        verify(reservationService).fulfill(1L);
    }
}
