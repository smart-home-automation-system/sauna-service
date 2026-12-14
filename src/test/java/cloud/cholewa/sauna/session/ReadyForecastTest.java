package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.config.SessionProperties;
import cloud.cholewa.sauna.probe.CabinReading;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

//The forecast of the readiness (HAS-602) on made-up cabins: the line of the last 5 min to 65 C, and nothing said while
//that line is not sound; the recorded sessions are ReadyForecastReplayTest
class ReadyForecastTest {

    private static final Instant EVENING = Instant.parse("2026-12-14T17:00:00Z");
    private static final SessionProperties PROPERTIES = new SessionProperties(new BigDecimal("3"), Duration.ofMinutes(10),
        new BigDecimal("65"), new BigDecimal("62"), Duration.ofMinutes(10), Duration.ofMinutes(90),
        Duration.ofMinutes(20), new BigDecimal("50"), Duration.ofMinutes(45));

    private final ReadyForecast sut = new ReadyForecast(PROPERTIES);

    //2 C a minute from 30 C: 45 C at minute 7.5, 20 C to go - ready 10 min later
    @Test
    void should_carry_the_rise_of_the_last_5_min_on_to_ready() {
        final Tracking tracking = heating(rising(30, 2, 16));

        assertThat(sut.of(tracking)).contains(EVENING.plusSeconds(450).plus(Duration.ofMinutes(10)));
    }

    //the line from the last reading at or before the start of the window, not from the oldest one held
    @Test
    void should_measure_the_window_from_its_last_reading_before_it() {
        final List<CabinReading> readings = new ArrayList<>(rising(25, 1, 10));
        readings.addAll(rising(29.5, 3, 11).stream()
            .map(reading -> new CabinReading(reading.celsius(), reading.at().plus(Duration.ofSeconds(300))))
            .toList());

        //from 29.5 C at minute 5 to 44.5 C at minute 10: 3 C a minute, 20.5 C to go
        assertThat(sut.of(heating(readings))).contains(EVENING.plus(Duration.ofMinutes(10)).plusSeconds(410));
    }

    //in the first minutes of a fire the rise still speeds up: below 20 C nothing is said; from 20 C on, 45 C to go at 2 C
    //a minute
    @Test
    void should_say_nothing_below_20_c() {
        assertThat(sut.of(heating(rising(5, 2.9, 11)))).isEmpty();
        assertThat(sut.of(heating(rising(10, 2, 11)))).contains(EVENING.plusSeconds(300 + 1350));
    }

    //29.11: the door opened, the line broken
    @Test
    void should_say_nothing_after_a_dip_in_the_window() {
        final List<CabinReading> readings = new ArrayList<>(rising(30, 2, 16));
        final CabinReading last = readings.removeLast();
        readings.add(new CabinReading(new BigDecimal("42.00"), last.at().minusSeconds(15)));
        readings.add(last);

        assertThat(sut.of(heating(readings))).isEmpty();
    }

    //a dip before the window is no longer counted
    @Test
    void should_forget_a_dip_before_the_window() {
        final List<CabinReading> readings = new ArrayList<>(rising(30, 2, 16));
        readings.add(2, new CabinReading(new BigDecimal("20.00"), EVENING.plusSeconds(45)));

        assertThat(sut.of(heating(readings))).isPresent();
    }

    //28.11: a plateau, or a slow fire - below 1 C a minute nothing is said
    @Test
    void should_say_nothing_of_a_slow_rise() {
        assertThat(sut.of(heating(rising(55, 0.95, 16)))).isEmpty();
        assertThat(sut.of(heating(rising(55, 1, 16)))).isPresent();
    }

    //the window not covered yet: no reading at or before its start
    @Test
    void should_say_nothing_before_the_window_is_covered() {
        assertThat(sut.of(heating(rising(30, 2, 10)))).isEmpty();
    }

    @Test
    void should_say_nothing_of_a_ready_session_or_an_idle_sauna() {
        final List<CabinReading> readings = rising(30, 2, 16);
        final SaunaSession ready = session().readyAt(EVENING);

        assertThat(sut.of(new Tracking(readings, ready, null, null, null, null))).isEmpty();
        assertThat(sut.of(new Tracking(readings, null, null, null, null, null))).isEmpty();
        assertThat(sut.of(Tracking.IDLE)).isEmpty();
    }

    //the readings every 30 s from EVENING, so many of them, rising by so much a minute
    private static List<CabinReading> rising(final double from, final double perMinute, final int count) {
        final List<CabinReading> readings = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            readings.add(new CabinReading(BigDecimal.valueOf(from + perMinute * i / 2).setScale(2, RoundingMode.HALF_UP),
                EVENING.plusSeconds(30L * i)));
        }
        return readings;
    }

    private static Tracking heating(final List<CabinReading> readings) {
        return new Tracking(readings, session(), null, null, null, null);
    }

    private static SaunaSession session() {
        return SaunaSession.started(new CabinReading(new BigDecimal("5.00"), EVENING.minus(Duration.ofMinutes(15))));
    }
}
