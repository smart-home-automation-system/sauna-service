package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.config.SessionProperties;
import cloud.cholewa.sauna.probe.CabinReading;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static cloud.cholewa.sauna.session.RecordedCabin.HOUSE;
import static org.assertj.core.api.Assertions.assertThat;

//The DoD of HAS-602: the forecast made at every reading of every recorded session - 28.11, 29.11 and 7.12 read every
//minute by heating-service, 10.12, 11.12 and 13.12 every 30 s by this service - against the time the session really got
//ready. In its last 10 min before ready it is never more than 5 min off; the error at 10 and 5 min before ready is the
//table of the README
class ReadyForecastReplayTest {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM");
    private static final Duration LAST = Duration.ofMinutes(10);
    private static final long MOST_OFF_SECONDS = Duration.ofMinutes(5).toSeconds();

    //the values of application.yaml
    private static final SessionProperties PROPERTIES = new SessionProperties(
        new BigDecimal("3"), Duration.ofMinutes(10), new BigDecimal("65"), new BigDecimal("62"), Duration.ofMinutes(10),
        Duration.ofMinutes(90), Duration.ofMinutes(20), new BigDecimal("50"), Duration.ofMinutes(45));

    private final SessionRules rules = new SessionRules(PROPERTIES);
    private final ReadyForecast sut = new ReadyForecast(PROPERTIES);

    @Test
    void should_forecast_every_recorded_session_within_5_min_in_its_last_10_min() {
        final List<Forecasts> sessions = sessions();

        final List<Made> shown = sessions.stream()
            .flatMap(session -> session.lastMinutes().stream())
            .filter(Made::shown)
            .toList();

        assertThat(sessions).hasSize(6);
        assertThat(shown).isNotEmpty()
            .allSatisfy(made -> assertThat(Math.abs(made.errorSeconds())).isLessThanOrEqualTo(MOST_OFF_SECONDS));
    }

    //the table of the README: the error at 10 and 5 min before ready (- early, + late, "none" while not said), the share
    //of the readings of the last 10 min that had one, and the worst of them
    @Test
    void should_err_as_the_readme_says() {
        assertThat(sessions()).extracting(Forecasts::summary).containsExactly(
            "28.11 @10 none @5 none shown 0/10 worst none",
            "29.11 @10 none @5 -3.2 shown 8/11 worst 3.9",
            "07.12 @10 -1.1 @5 -1.1 shown 11/11 worst 1.4",
            "10.12 @10 -3.9 @5 -2.0 shown 21/21 worst 3.8",
            "11.12 @10 -1.4 @5 -1.4 shown 22/22 worst 2.2",
            "13.12 @10 -2.3 @5 -1.5 shown 21/21 worst 2.2");
    }

    //28.11 crept to ready on a plateau at 63.9 C: no forecast, rather than a wrong one
    @Test
    void should_say_nothing_of_a_session_creeping_to_ready() {
        assertThat(sessions().getFirst().lastMinutes()).allSatisfy(made -> assertThat(made.shown()).isFalse());
    }

    private List<Forecasts> sessions() {
        final List<Forecasts> sessions = new ArrayList<>();
        sessions.addAll(replay(RecordedCabin.all()));
        sessions.addAll(replay(RecordedCabin.stored()));
        return sessions;
    }

    //every reading through the rules, the forecast read after it while the session heats; a session counted once it got
    //ready
    private List<Forecasts> replay(final List<CabinReading> readings) {
        final Map<Instant, Forecasts> byStart = new LinkedHashMap<>();
        Tracking tracking = Tracking.IDLE;
        for (final CabinReading reading : readings) {
            tracking = rules.next(tracking, reading).next();
            final SaunaSession open = tracking.open();
            if (open == null) {
                continue;
            }
            final Forecasts forecasts = byStart.computeIfAbsent(open.startedAt(), Forecasts::new);
            if (open.isReady()) {
                forecasts.readyAt = open.readyAt();
            } else {
                forecasts.made.add(new Made(reading.at(), sut.of(tracking).orElse(null), null));
            }
        }
        return byStart.values().stream().filter(forecasts -> forecasts.readyAt != null).toList();
    }

    //a forecast made at a reading - null when none was said - and the readiness it is judged against
    private record Made(Instant at, Instant forecast, Instant readyAt) {

        boolean shown() {
            return forecast != null;
        }

        long errorSeconds() {
            return Duration.between(readyAt, forecast).toSeconds();
        }
    }

    private static final class Forecasts {

        private final Instant startedAt;
        private final List<Made> made = new ArrayList<>();
        private Instant readyAt;

        private Forecasts(final Instant startedAt) {
            this.startedAt = startedAt;
        }

        //the forecasts made in the last 10 min before ready, with the readiness they are judged against
        private List<Made> lastMinutes() {
            return made.stream()
                .filter(one -> !one.at().isBefore(readyAt.minus(LAST)))
                .map(one -> new Made(one.at(), one.forecast(), readyAt))
                .toList();
        }

        private String summary() {
            final List<Made> last = lastMinutes();
            final List<Made> shown = last.stream().filter(Made::shown).toList();
            final String worst = shown.stream()
                .map(one -> Math.abs(one.errorSeconds()))
                .max(Long::compare)
                .map(seconds -> String.format(Locale.ROOT, "%.1f", seconds / 60.0))
                .orElse("none");
            return "%s @10 %s @5 %s shown %d/%d worst %s".formatted(DAY.format(startedAt.atZone(HOUSE)),
                before(10), before(5), shown.size(), last.size(), worst);
        }

        //the last forecast made at or before so many minutes before ready
        private String before(final int minutes) {
            final Instant at = readyAt.minus(Duration.ofMinutes(minutes));
            return made.stream()
                .map(one -> new Made(one.at(), one.forecast(), readyAt))
                .filter(one -> !one.at().isAfter(at))
                .reduce((earlier, later) -> later)
                .filter(Made::shown)
                .map(one -> minutes(one.errorSeconds()))
                .orElse("none");
        }
    }

    private static String minutes(final long seconds) {
        return String.format(Locale.ROOT, "%+.1f", seconds / 60.0);
    }
}
