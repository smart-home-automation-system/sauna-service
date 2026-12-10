package cloud.cholewa.sauna.preheat;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One read of the preheat plug (HAS-595). A plug that did not answer is {@code reachable} false with nothing else known -
 * never read as off.
 *
 * @param reachable   whether the plug answered {@code Switch.GetStatus}
 * @param on          the output; {@code null} when the plug did not answer
 * @param power       the draw in W, one decimal; {@code null} when the plug did not answer or sent none
 * @param safetyOffAt when a timer of the output switches it over - the safety timer of an on of the service, or
 *                    whatever timer the plug runs; {@code null} while none runs
 * @param at          when the plug was read
 */
public record PlugReading(boolean reachable, Boolean on, BigDecimal power, Instant safetyOffAt, Instant at) {

    static PlugReading unreachable(final Instant at) {
        return new PlugReading(false, null, null, null, at);
    }

    boolean isOn() {
        return Boolean.TRUE.equals(on);
    }
}
