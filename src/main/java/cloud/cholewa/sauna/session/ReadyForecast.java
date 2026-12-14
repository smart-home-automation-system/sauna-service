package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.config.SessionProperties;
import cloud.cholewa.sauna.probe.CabinReading;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * When the heating session will be ready (HAS-602, epic HAS-588) - pure, no I/O. The rise of the cabin over the last
 * {@link #WINDOW} carried on in a straight line to ready-above, said only while that line is sound:
 * <ul>
 *     <li>the open session is heating, not ready;</li>
 *     <li>the cabin is at {@link #FROM} or more - in the first minutes of a fire the rise still speeds up, and a line
 *     drawn then was 5 to 35 min late on the recorded sessions;</li>
 *     <li>a reading at or before the start of the window is known, and no reading in the window is lower than the one
 *     before it - a door opened breaks the line (29.11);</li>
 *     <li>the cabin rose by {@link #LEAST_RISE} a minute or more over the window - a slow fire, or a plateau (28.11), is
 *     not forecast.</li>
 * </ul>
 * The rise slows as the cabin warms, so the line is a little early: 1 to 4 min in the last 10 min before ready on the
 * six sessions recorded from 2026-11-28 to 2026-12-13 (outside -7 to +3 C), never more than 5 - pinned by
 * {@code ReadyForecastReplayTest}. Reads {@link Tracking#recent()}, the window of the start rule, so start-within must
 * cover {@link #WINDOW} (10 min in the manifest); a shorter one gives no forecast.
 */
@Component
@RequiredArgsConstructor
public class ReadyForecast {

    static final Duration WINDOW = Duration.ofMinutes(5);
    //C a minute
    static final BigDecimal LEAST_RISE = BigDecimal.ONE;
    //C
    static final BigDecimal FROM = new BigDecimal("20");

    private static final BigDecimal SECONDS_A_MINUTE = BigDecimal.valueOf(60);

    private final SessionProperties properties;

    //the time the open session is expected to be ready; empty while there is none to say
    Optional<Instant> of(final Tracking tracking) {
        final SaunaSession open = tracking.open();
        final List<CabinReading> recent = tracking.recent();
        if (open == null || open.isReady() || recent.isEmpty()) {
            return Optional.empty();
        }
        final CabinReading last = recent.getLast();
        if (last.celsius().compareTo(FROM) < 0) {
            return Optional.empty();
        }
        return base(recent, last.at().minus(WINDOW))
            .filter(base -> steady(recent, base))
            .flatMap(base -> line(base, last));
    }

    //the last reading at or before the start of the window
    private static Optional<CabinReading> base(final List<CabinReading> recent, final Instant windowStart) {
        return recent.stream()
            .filter(reading -> !reading.at().isAfter(windowStart))
            .reduce((earlier, later) -> later);
    }

    //no reading from the base on lower than the one before it
    private static boolean steady(final List<CabinReading> recent, final CabinReading base) {
        final List<CabinReading> window = recent.subList(recent.indexOf(base), recent.size());
        for (int i = 1; i < window.size(); i++) {
            if (window.get(i).celsius().compareTo(window.get(i - 1).celsius()) < 0) {
                return false;
            }
        }
        return true;
    }

    private Optional<Instant> line(final CabinReading base, final CabinReading last) {
        final long seconds = Duration.between(base.at(), last.at()).toSeconds();
        final BigDecimal perMinute = last.celsius().subtract(base.celsius())
            .multiply(SECONDS_A_MINUTE)
            .divide(BigDecimal.valueOf(seconds), MathContext.DECIMAL64);
        if (perMinute.compareTo(LEAST_RISE) < 0) {
            return Optional.empty();
        }
        final long toReady = properties.readyAbove().subtract(last.celsius())
            .max(BigDecimal.ZERO)
            .multiply(SECONDS_A_MINUTE)
            .divide(perMinute, MathContext.DECIMAL64)
            .longValue();
        return Optional.of(last.at().plusSeconds(toReady));
    }
}
