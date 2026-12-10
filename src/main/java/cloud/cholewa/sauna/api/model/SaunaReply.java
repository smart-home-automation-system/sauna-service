package cloud.cholewa.sauna.api.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * {@code GET /home/sauna} (HAS-592, HAS-593): what the service knows of the cabin now.<br>
 * {@code temperature} - the last reading of the cabin probe, in C, however old; left out while the service has not read
 * the probe since its start - never a default.<br>
 * {@code measuredAt} - when that reading was taken, wall-clock time of the house; left out with it.<br>
 * {@code stale} - no reading for 3 min (six polls) or none at all: the temperature is not the cabin of now.<br>
 * {@code session} - the open session (HAS-593); left out while the sauna is idle, and before the service read its
 * sessions back after a start.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SaunaReply(BigDecimal temperature, LocalDateTime measuredAt, boolean stale, Session session) {

    /**
     * {@code state} - {@code heating} until the cabin first went above the ready threshold, then {@code ready}.<br>
     * {@code startedAt}, {@code readyAt} - wall-clock time of the house, to the second; {@code readyAt} left out while
     * heating.<br>
     * {@code peak} - the highest reading of the session so far, in C.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Session(String state, LocalDateTime startedAt, LocalDateTime readyAt, BigDecimal peak) {
    }
}
