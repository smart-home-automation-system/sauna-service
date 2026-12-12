package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.config.PreheatProperties;
import cloud.cholewa.sauna.config.SessionProperties;
import cloud.cholewa.sauna.energy.LoadShedding;
import cloud.cholewa.sauna.preheat.Action;
import cloud.cholewa.sauna.preheat.Automation;
import cloud.cholewa.sauna.preheat.Decision;
import cloud.cholewa.sauna.preheat.PlugReading;
import cloud.cholewa.sauna.preheat.Preheat;
import cloud.cholewa.sauna.preheat.PreheatReason;
import cloud.cholewa.sauna.preheat.PreheatRules;
import cloud.cholewa.sauna.preheat.Situation;
import cloud.cholewa.sauna.probe.CabinReading;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import static cloud.cholewa.sauna.session.RecordedCabin.HOUSE;
import static org.assertj.core.api.Assertions.assertThat;

//The DoD of HAS-596: the cabin as it was recorded (2026-11-02..12-09) replayed through the rules of the sessions and the
//automation of the preheat, the plug following every command at once and switching itself off when its timer runs out -
//on at the start of each of the three sessions, off at its end, and never cut by its timer in between
class PreheatReplayTest {

    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("dd.MM HH:mm");
    private static final Duration SAFETY = Duration.ofMinutes(135);
    private static final LoadShedding NO_SHEDDING = new LoadShedding(false);

    //the values of application.yaml
    private final SessionRules sessions = new SessionRules(new SessionProperties(
        new BigDecimal("3"), Duration.ofMinutes(10), new BigDecimal("65"), new BigDecimal("62"), Duration.ofMinutes(10),
        Duration.ofMinutes(90), Duration.ofMinutes(20), new BigDecimal("50"), Duration.ofMinutes(45)));
    private final PreheatRules preheat = new PreheatRules(new PreheatProperties("192.0.2.43", Duration.ofHours(2),
        SAFETY, Duration.ofHours(1), true));

    //28.11, 29.11 and 7.12 (23:07 by cooling); nothing on the idle days of more than a month
    @Test
    void should_switch_on_at_the_start_and_off_at_the_end_of_the_three_recorded_sessions() {
        assertThat(replay(RecordedCabin.all(), null)).containsExactly(
            "on 28.11 18:32", "off 28.11 20:54",
            "on 29.11 19:42", "off 29.11 23:14",
            "on 07.12 19:22", "off 07.12 23:07");
    }

    //7.12 ended by hand at 21:20: off at once, and no on while the cabin cools
    @Test
    void should_switch_off_at_an_end_by_hand() {
        assertThat(replay(RecordedCabin.between(LocalDateTime.of(2026, 12, 7, 18, 0), LocalDateTime.of(2026, 12, 8, 3, 0)),
            house(2026, 12, 7, 21, 20))).containsExactly("on 07.12 19:22", "off 07.12 21:20");
    }

    //the evening of 7.12, close to four hours: the timer renewed every hour, never run out
    @Test
    void should_renew_the_timer_through_a_long_evening() {
        final List<String> events = new ArrayList<>();

        replay(RecordedCabin.between(LocalDateTime.of(2026, 12, 7, 18, 0), LocalDateTime.of(2026, 12, 8, 3, 0)), null,
            events);

        assertThat(events).containsExactly("on 07.12 19:22", "renew 07.12 20:22", "renew 07.12 21:23",
            "renew 07.12 22:23", "off 07.12 23:07");
    }

    private List<String> replay(final List<CabinReading> readings, final Instant handEndAt) {
        final List<String> events = new ArrayList<>();
        replay(readings, handEndAt, events);
        return events.stream().filter(event -> !event.startsWith("renew")).toList();
    }

    private void replay(final List<CabinReading> readings, final Instant handEndAt, final List<String> events) {
        final Plug plug = new Plug();
        Tracking tracking = Tracking.IDLE;
        Automation automation = Automation.at(readings.getFirst().at().minusSeconds(60));
        boolean handEndDone = handEndAt == null;
        for (final CabinReading reading : readings) {
            if (!handEndDone && !reading.at().isBefore(handEndAt)) {
                tracking = sessions.end(tracking, handEndAt, EndedBy.DASHBOARD).next();
                handEndDone = true;
            }
            tracking = sessions.next(tracking, reading).next();
            plug.timerAt(reading.at(), events);
            final Situation situation = new Situation(true, tracking.open(), plug.preheat, plug.reading(reading.at()),
                null, true, reading.at());
            Decision decision = preheat.decide(automation, situation);
            if (decision.action() == Action.READ_ENERGY) {
                decision = preheat.decide(automation, new Situation(true, tracking.open(), plug.preheat,
                    plug.reading(reading.at()), NO_SHEDDING, true, reading.at()));
            }
            automation = decision.next();
            plug.apply(decision.action(), reading.at(), events);
        }
    }

    private static Instant house(final int year, final int month, final int day, final int hour, final int minute) {
        return LocalDateTime.of(year, month, day, hour, minute).atZone(HOUSE).toInstant();
    }

    private static String minute(final Instant at) {
        return MINUTE.format(at.atZone(HOUSE));
    }

    //the plug as the commands leave it, its safety timer included, and the open preheat as the service would store it
    private static final class Plug {

        private boolean on;
        private Instant safetyOffAt;
        private Preheat preheat;

        private PlugReading reading(final Instant at) {
            return new PlugReading(true, on, new BigDecimal(on ? "1845.2" : "0.0"), safetyOffAt, at);
        }

        private void timerAt(final Instant at, final List<String> events) {
            if (on && safetyOffAt != null && !at.isBefore(safetyOffAt)) {
                on = false;
                safetyOffAt = null;
                events.add("timer off " + minute(at));
            }
        }

        private void apply(final Action action, final Instant at, final List<String> events) {
            switch (action) {
                case START, RESEND_ON -> {
                    switchOn(at);
                    if (preheat == null) {
                        preheat = new Preheat(1L, at, PreheatReason.SESSION, null);
                    }
                    events.add("on " + minute(at));
                }
                case RENEW -> {
                    switchOn(at);
                    events.add("renew " + minute(at));
                }
                case END, RESEND_OFF -> {
                    on = false;
                    safetyOffAt = null;
                    preheat = null;
                    events.add("off " + minute(at));
                }
                case CLOSE -> preheat = null;
                default -> {
                    //nothing sent
                }
            }
        }

        private void switchOn(final Instant at) {
            on = true;
            safetyOffAt = at.plus(SAFETY);
        }
    }
}
