package cloud.cholewa.sauna.probe;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One reading of the probe of the cabin (HAS-592).
 *
 * @param celsius the temperature as the device gave it, to two decimals
 * @param at      when the device answered it - the clock of the service, not of the device
 */
public record CabinReading(BigDecimal celsius, Instant at) {
}
