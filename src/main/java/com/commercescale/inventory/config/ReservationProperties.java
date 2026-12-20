
package com.commercescale.inventory.config;

import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

@Component
@Validated
@ConfigurationProperties(prefix = "app.inventory")
public class ReservationProperties {

    @Positive(message = "Reservation TTL must be greater than zero")
    private long reservationTtlMinutes = 15;

    public long getReservationTtlMinutes() {
        return reservationTtlMinutes;
    }

    public void setReservationTtlMinutes(long reservationTtlMinutes) {
        this.reservationTtlMinutes = reservationTtlMinutes;
    }
}
