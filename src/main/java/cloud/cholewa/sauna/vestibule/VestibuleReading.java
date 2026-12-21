package cloud.cholewa.sauna.vestibule;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One reading of the thermometer of the vestibule (HAS-603).
 *
 * @param celsius the temperature as the gateway holds it, to two decimals
 * @param at      when the gateway heard the sensor send it - its {@code last_updated_ts}, never later than the read
 */
public record VestibuleReading(BigDecimal celsius, Instant at) {
}
