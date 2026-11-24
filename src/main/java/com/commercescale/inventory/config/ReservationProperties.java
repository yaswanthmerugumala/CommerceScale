
package com.commercescale.inventory.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.inventory")
public class ReservationProperties {

    private long reservationTtlMinutes = 15;

    public long getReservationTtlMinutes() {
        return reservationTtlMinutes;
    }

    public void setReservationTtlMinutes(long reservationTtlMinutes) {
        if (reservationTtlMinutes <= 0) {
            throw new IllegalArgumentException(
                    "Reservation TTL must be greater than zero"
            );
        }

        this.reservationTtlMinutes = reservationTtlMinutes;
    }
}
