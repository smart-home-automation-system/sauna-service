package cloud.cholewa.sauna.api.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * {@code GET /home/sauna} (HAS-592): what the service knows of the cabin now.<br>
 * {@code temperature} - the last reading of the cabin probe, in C, however old; left out while the service has not read
 * the probe since its start - never a default.<br>
 * {@code measuredAt} - when that reading was taken, wall-clock time of the house; left out with it.<br>
 * {@code stale} - no reading for 3 min (six polls) or none at all: the temperature is not the cabin of now.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SaunaReply(BigDecimal temperature, LocalDateTime measuredAt, boolean stale) {
}
