package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.config.SessionProperties;
import cloud.cholewa.sauna.probe.CabinReading;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cloud.cholewa.sauna.session.RecordedCabin.HOUSE;
import static org.assertj.core.api.Assertions.assertThat;

//The rules of the sessions (HAS-593) and of what the household is told of them (HAS-594) on the cabin as it was
//recorded from 2026-11-02 to 2026-12-09 - the three sessions of 28.11, 29.11 and 7.12 and every idle day around them -
//and on made-up cabins for what the recording never showed
class SessionRulesTest {

    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("dd.MM HH:mm");
    private static final Instant EVENING = Instant.parse("2026-12-10T17:00:00Z");

    //the values of application.yaml
    private final SessionRules sut = new SessionRules(new SessionProperties(
        new BigDecimal("3"), Duration.ofMinutes(10), new BigDecimal("65"), new BigDecimal("62"), Duration.ofMinutes(10),
        Duration.ofMinutes(90), Duration.ofMinutes(20), new BigDecimal("50"), Duration.ofMinutes(45)));

    //the DoD: 19:22 / 19:44 / 23:07 for 7.12, no false end on the door dips of 29.11 (below 62 C from 20:29 to 20:32),
    //and every idle day of more than a month gives no session
    @Test
    void should_read_the_three_recorded_sessions_and_nothing_on_the_idle_days() {
        final Replay replay = replay(RecordedCabin.all(), null, List.of());

        assertThat(replay.sessions()).extracting(SessionRulesTest::summary).containsExactly(
            "28.11 18:32 1.88 ready 28.11 20:16 peak 66.56 at 28.11 20:22 ended 28.11 20:54 by COOLED",
            "29.11 19:42 4.50 ready 29.11 20:21 peak 104.69 at 29.11 21:22 ended 29.11 23:14 by COOLED",
            "07.12 19:22 2.31 ready 07.12 19:44 peak 107.94 at 07.12 21:12 ended 07.12 23:07 by COOLED");
    }

    @Test
    void should_find_no_session_in_a_month_of_idle_readings() {
        final Replay replay = replay(
            RecordedCabin.between(LocalDateTime.of(2026, 11, 2, 0, 0), LocalDateTime.of(2026, 11, 28, 12, 0)), null,
            List.of());

        assertThat(replay.sessions()).isEmpty();
    }

    //the dips of 29.11: the door opened, 58.62 C at the lowest, 3 min below 62 C - never an end
    @Test
    void should_not_end_a_session_on_the_door_dips() {
        final Replay replay = replay(
            RecordedCabin.between(LocalDateTime.of(2026, 11, 29, 18, 0), LocalDateTime.of(2026, 11, 29, 22, 0)), null,
            List.of());

        assertThat(replay.sessions()).singleElement().satisfies(session -> {
            assertThat(session.isReady()).isTrue();
            assertThat(session.isOpen()).isTrue();
        });
    }

    //the DoD: the session of 7.12 ended by hand at 21:20 - the cabin was still above 97 C and rose by 2.5 C after the
    //button - opens no new session and reopens none while it cools
    @Test
    void should_open_no_session_after_an_end_by_hand_while_the_cabin_cools() {
        final Replay replay = replay(
            RecordedCabin.between(LocalDateTime.of(2026, 12, 7, 18, 0), LocalDateTime.of(2026, 12, 8, 3, 0)),
            house(2026, 12, 7, 21, 20), List.of());

        assertThat(replay.sessions()).extracting(SessionRulesTest::summary).containsExactly(
            "07.12 19:22 2.31 ready 07.12 19:44 peak 107.94 at 07.12 21:12 ended 07.12 21:20 by DASHBOARD");
        assertThat(replay.lastChange()).isEqualTo(house(2026, 12, 7, 21, 20));
    }

    //the DoD of HAS-605: the door log of 7.12 replayed with its readings - the last report 21:18:08, the peak 21:12 -
    //ends the session at 22:03, 45 min of silence later, with ended_at the last report; no new session after it
    @Test
    void should_end_the_session_of_7_12_by_the_silence_of_the_door() {
        final Replay replay = replay(
            RecordedCabin.between(LocalDateTime.of(2026, 12, 7, 18, 0), LocalDateTime.of(2026, 12, 8, 3, 0)), null,
            RecordedCabin.door());

        assertThat(replay.sessions()).extracting(SessionRulesTest::summary).containsExactly(
            "07.12 19:22 2.31 ready 07.12 19:44 peak 107.94 at 07.12 21:12 ended 07.12 21:18 by DOOR");
        assertThat(replay.sessions().getFirst().endedAt()).isEqualTo(Instant.parse("2026-12-07T20:18:08Z"));
        assertThat(minute(replay.lastChange())).isEqualTo("07.12 22:03");
    }

    //the DoD of HAS-605: the same evening without a report of the door - a flat battery - ends by cooling, as before
    @Test
    void should_end_a_session_without_door_reports_by_cooling() {
        final Replay replay = replay(
            RecordedCabin.between(LocalDateTime.of(2026, 12, 7, 18, 0), LocalDateTime.of(2026, 12, 8, 3, 0)), null,
            List.of());

        assertThat(replay.sessions()).extracting(SessionRulesTest::summary).containsExactly(
            "07.12 19:22 2.31 ready 07.12 19:44 peak 107.94 at 07.12 21:12 ended 07.12 23:07 by COOLED");
    }

    //a report while the sauna is idle is not kept: it says nothing of a session that starts later
    @Test
    void should_keep_no_door_report_while_idle() {
        assertThat(Tracking.IDLE.heard(EVENING)).isEqualTo(Tracking.IDLE);
    }

    @Test
    void should_end_a_ready_session_once_the_door_stayed_silent() {
        Tracking tracking = feed(Tracking.IDLE, "20.00", "40.00", "70.00").next().heard(at(5));
        for (int minute = 6; minute < 50; minute++) {
            tracking = sut.next(tracking, reading(minute, "69.00")).next();
            assertThat(tracking.open()).isNotNull();
        }

        final Step step = sut.next(tracking, reading(50, "68.00"));

        assertThat(step.changed().endedBy()).isEqualTo(EndedBy.DOOR);
        assertThat(step.changed().endedAt()).isEqualTo(at(5));
        assertThat(step.next().open()).isNull();
        assertThat(step.next().rearmable()).isEqualTo(step.changed());
    }

    //the cabin still rising: somebody stokes the stove, so the silence counts from the new maximum
    @Test
    void should_count_the_silence_of_the_door_from_a_later_new_maximum() {
        Tracking tracking = feed(Tracking.IDLE, "20.00", "40.00", "70.00").next().heard(at(3));
        tracking = sut.next(tracking, reading(20, "80.00")).next();
        for (int minute = 21; minute < 65; minute++) {
            tracking = sut.next(tracking, reading(minute, "79.00")).next();
            assertThat(tracking.open()).isNotNull();
        }

        final Step step = sut.next(tracking, reading(65, "78.00"));

        assertThat(step.changed().endedBy()).isEqualTo(EndedBy.DOOR);
        assertThat(step.changed().endedAt()).isEqualTo(at(3));
    }

    //heating: the door rule waits for ready - the readiness is a new maximum, so the silence counts from it - and a door
    //heard last before ready ends the session at its readiness
    @Test
    void should_end_by_the_door_only_after_ready_and_never_before_the_readiness() {
        Tracking tracking = feed(Tracking.IDLE, "20.00", "40.00").next().heard(at(1));
        for (int minute = 2; minute < 60; minute++) {
            tracking = sut.next(tracking, reading(minute, "40.00")).next();
            assertThat(tracking.open()).isNotNull();
        }
        tracking = sut.next(tracking, reading(60, "70.00")).next();
        assertThat(tracking.open().readyAt()).isEqualTo(at(60));
        for (int minute = 61; minute < 105; minute++) {
            tracking = sut.next(tracking, reading(minute, "69.00")).next();
            assertThat(tracking.open()).isNotNull();
        }

        final Step step = sut.next(tracking, reading(105, "69.00"));

        assertThat(step.changed().endedBy()).isEqualTo(EndedBy.DOOR);
        assertThat(step.changed().endedAt()).isEqualTo(at(60));
    }

    //the cooling is the time the cabin says: below 62 C for 10 min ends by cooling, whatever the door
    @Test
    void should_end_by_cooling_before_the_door_when_both_hold() {
        Tracking tracking = feed(Tracking.IDLE, "20.00", "40.00", "70.00").next().heard(at(30));
        for (int minute = 40; minute < 50; minute++) {
            tracking = sut.next(tracking, reading(minute, "61.00")).next();
        }

        final Step step = sut.next(tracking, reading(50, "60.00"));

        assertThat(step.changed().endedBy()).isEqualTo(EndedBy.COOLED);
    }

    //a reopened session counts only the door heard after the reopening
    @Test
    void should_forget_the_door_of_before_an_end_when_the_session_is_reopened() {
        final Tracking ready = feed(Tracking.IDLE, "20.00", "40.00", "70.00").next().heard(at(3));
        final Step ended = sut.end(ready, at(4), EndedBy.DASHBOARD);

        final Step reopened = feed(ended.next().stored(ended.changed().withId(7L)), reading(5, "60.00"),
            reading(6, "63.00"));
        Tracking tracking = reopened.next();
        assertThat(tracking.open()).isNotNull();
        assertThat(tracking.doorAt()).isNull();
        for (int minute = 7; minute < 120; minute++) {
            tracking = sut.next(tracking, reading(minute, "66.00")).next();
        }

        assertThat(tracking.open()).isNotNull();
    }

    //after a restart: the last report of the door counts for the open session only when it came after its start and
    //less than door-silent ago - an older one may be of before an end by the door that a relit fire reopened
    @Test
    void should_restore_the_last_report_of_the_door_of_the_open_session() {
        final SaunaSession open = new SaunaSession(3L, at(-60), new BigDecimal("2.00"), at(-30), new BigDecimal("90.00"),
            at(-20), null, null);

        assertThat(sut.restore(open, null, List.of(), at(-10), at(0)).doorAt()).isEqualTo(at(-10));
        assertThat(sut.restore(open, null, List.of(), at(-61), at(0)).doorAt()).isNull();
        assertThat(sut.restore(open, null, List.of(), at(-10), at(35)).doorAt()).isNull();
        assertThat(sut.restore(null, null, List.of(), at(-10), at(0)).doorAt()).isNull();
    }

    @Test
    void should_keep_the_later_report_of_the_door() {
        final Tracking open = feed(Tracking.IDLE, "20.00", "40.00").next();

        assertThat(open.heard(at(5)).heard(at(4)).doorAt()).isEqualTo(at(5));
    }

    @Test
    void should_start_on_a_rise_within_the_window_with_the_reading_that_made_it() {
        final Step step = feed(Tracking.IDLE, "20.00", "21.00", "22.00", "23.00");

        assertThat(step.changed()).isEqualTo(new SaunaSession(null, at(3), new BigDecimal("23.00"), null,
            new BigDecimal("23.00"), at(3), null, null));
        assertThat(step.next().open()).isEqualTo(step.changed());
    }

    //a rise of 3 C over 11 min is no start: the oldest reading left the window
    @Test
    void should_not_start_on_a_rise_slower_than_the_window() {
        final Step step = feed(Tracking.IDLE, reading(0, "20.00"), reading(6, "21.50"), reading(11, "23.00"));

        assertThat(step.next().open()).isNull();
        assertThat(step.changed()).isNull();
    }

    //65 C is not above 65 C
    @Test
    void should_be_ready_at_the_first_reading_above_the_threshold() {
        final Step heating = feed(Tracking.IDLE, "20.00", "30.00", "65.00");
        assertThat(heating.next().open().isReady()).isFalse();

        final Step ready = sut.next(heating.next(), reading(3, "65.06"));

        assertThat(ready.changed().readyAt()).isEqualTo(at(3));
        assertThat(ready.changed().peakTemperature()).isEqualByComparingTo("65.06");
    }

    //after ready, 9 min below 62 C and back above it is no end; the 10 min that follow are
    @Test
    void should_end_by_cooling_only_after_the_whole_time_below_without_a_break() {
        Tracking tracking = feed(Tracking.IDLE, "20.00", "40.00", "70.00").next();
        for (int minute = 3; minute <= 12; minute++) {
            tracking = sut.next(tracking, reading(minute, "61.00")).next();
        }
        assertThat(tracking.open()).isNotNull();
        tracking = sut.next(tracking, reading(13, "62.00")).next();
        for (int minute = 14; minute < 24; minute++) {
            tracking = sut.next(tracking, reading(minute, "61.00")).next();
            assertThat(tracking.open()).isNotNull();
        }

        final Step step = sut.next(tracking, reading(24, "60.00"));

        assertThat(step.changed().endedAt()).isEqualTo(at(24));
        assertThat(step.changed().endedBy()).isEqualTo(EndedBy.COOLED);
        assertThat(step.next().open()).isNull();
        assertThat(step.next().rearmable()).isNull();
    }

    //a fire that never caught: 90 min after the last new maximum
    @Test
    void should_abandon_a_session_never_ready_after_long_without_a_new_maximum() {
        Tracking tracking = feed(Tracking.IDLE, "20.00", "30.00", "40.00").next();
        for (int minute = 3; minute < 92; minute++) {
            tracking = sut.next(tracking, reading(minute, "39.00")).next();
        }
        assertThat(tracking.open()).isNotNull();

        final Step step = sut.next(tracking, reading(92, "38.50"));

        assertThat(step.changed().endedAt()).isEqualTo(at(92));
        assertThat(step.changed().endedBy()).isEqualTo(EndedBy.ABANDONED);
        assertThat(step.next().rearmable()).isEqualTo(step.changed());
    }

    //after an end by hand the cabin is still hot: a rise reopens the same row, ready and peak kept
    @Test
    void should_reopen_the_session_ended_by_hand_on_a_rise_while_the_cabin_is_hot() {
        final Tracking ready = feed(Tracking.IDLE, "20.00", "40.00", "70.00").next();
        final Step ended = sut.end(ready, at(3), EndedBy.DASHBOARD);
        final SaunaSession stored = ended.changed().withId(7L);

        final Step step = feed(ended.next().stored(stored), reading(4, "60.00"), reading(5, "63.00"));

        assertThat(step.changed()).isEqualTo(new SaunaSession(7L, at(1), new BigDecimal("40.00"), at(2),
            new BigDecimal("70.00"), at(2), null, null));
        assertThat(step.next().rearmable()).isNull();
    }

    //a fire that stalled and was relit: the reopened session is given the whole time again, not abandoned at once although
    //its peak is older than 90 min
    @Test
    void should_give_a_reopened_session_never_ready_the_whole_time_again() {
        Tracking tracking = feed(Tracking.IDLE, "20.00", "30.00", "60.00").next();
        for (int minute = 3; minute <= 92; minute++) {
            tracking = sut.next(tracking, reading(minute, "55.00")).next();
        }
        assertThat(tracking.rearmable().endedBy()).isEqualTo(EndedBy.ABANDONED);

        final Step reopened = feed(tracking, reading(93, "54.00"), reading(94, "57.00"));
        assertThat(reopened.changed().endedAt()).isNull();

        tracking = reopened.next();
        for (int minute = 95; minute < 184; minute++) {
            tracking = sut.next(tracking, reading(minute, "58.00")).next();
            assertThat(tracking.open()).isNotNull();
        }
        final Step abandoned = sut.next(tracking, reading(184, "58.00"));
        assertThat(abandoned.changed().endedBy()).isEqualTo(EndedBy.ABANDONED);
        assertThat(abandoned.changed().endedAt()).isEqualTo(at(184));
    }

    //once below 50 C the session ended by hand is over for good: a rise is a new session
    @Test
    void should_start_a_new_session_after_the_cabin_fell_below_the_rearm_bound() {
        final Tracking ready = feed(Tracking.IDLE, "20.00", "40.00", "70.00").next();
        final Step ended = sut.end(ready, at(3), EndedBy.DASHBOARD);

        final Step step = feed(ended.next(), reading(30, "49.00"), reading(31, "52.00"));

        assertThat(step.changed().id()).isNull();
        assertThat(step.changed().startedAt()).isEqualTo(at(31));
    }

    //a session ended by cooling is never reopened
    @Test
    void should_never_reopen_a_session_ended_by_cooling() {
        final Tracking cooled = new Tracking(List.of(), null, null, null, null, null);

        final Step step = feed(cooled, reading(0, "55.00"), reading(1, "58.00"));

        assertThat(step.changed().id()).isNull();
        assertThat(step.changed().readyAt()).isNull();
    }

    @Test
    void should_change_nothing_on_an_end_without_an_open_session() {
        final Step step = sut.end(Tracking.IDLE, EVENING, EndedBy.DASHBOARD);

        assertThat(step.changed()).isNull();
        assertThat(step.next()).isEqualTo(Tracking.IDLE);
    }

    //after a restart in the cooling of a ready session: below the bound since the first of the trailing readings below it
    @Test
    void should_restore_how_long_a_ready_session_has_been_below_the_end_bound() {
        final SaunaSession open = new SaunaSession(3L, at(-60), new BigDecimal("2.00"), at(-30), new BigDecimal("90.00"),
            at(-20), null, null);

        final Tracking tracking = sut.restore(open, null, List.of(reading(2, "61.50"), reading(0, "61.00"),
            reading(1, "62.10"), reading(3, "61.00")), null, at(3));

        assertThat(tracking.open()).isEqualTo(open);
        assertThat(tracking.belowSince()).isEqualTo(at(2));
        assertThat(tracking.recent()).extracting(CabinReading::at).containsExactly(at(0), at(1), at(2), at(3));
        assertThat(tracking.rearmable()).isNull();
    }

    @Test
    void should_restore_an_idle_sauna_with_the_session_that_may_be_reopened() {
        final SaunaSession rearmable = new SaunaSession(3L, at(-60), new BigDecimal("2.00"), at(-30),
            new BigDecimal("90.00"), at(-20), at(-5), EndedBy.DASHBOARD);

        final Tracking tracking = sut.restore(null, rearmable, List.of(), null, EVENING);

        assertThat(tracking).isEqualTo(new Tracking(List.of(), null, null, null, rearmable, null));
    }

    //the DoD of HAS-594: the three recorded sessions replayed give exactly these messages - the stall of 28.11 on its
    //plateau at 63.9 C, never on 29.11 and 7.12 - and nothing on the idle days
    @Test
    void should_tell_exactly_these_messages_of_the_three_recorded_sessions() {
        assertThat(notices(RecordedCabin.all())).containsExactly(
            "28.11 18:32 STARTED",
            "28.11 19:35 STALLED",
            "28.11 20:16 READY",
            "29.11 19:42 STARTED",
            "29.11 20:21 READY",
            "07.12 19:22 STARTED",
            "07.12 19:44 READY");
    }

    @Test
    void should_tell_nothing_without_an_open_session() {
        assertThat(sut.due(Tracking.IDLE, EVENING)).isEmpty();
    }

    @Test
    void should_tell_the_start_once() {
        final Tracking started = feed(Tracking.IDLE, "20.00", "21.00", "22.00", "23.00").next();
        assertThat(sut.due(started, at(3))).containsExactly(Notice.STARTED);

        assertThat(sut.due(told(started, Notice.STARTED), at(4))).isEmpty();
    }

    //a session found ready after a restart is told its start first
    @Test
    void should_tell_the_start_before_the_readiness() {
        final Tracking ready = feed(Tracking.IDLE, "20.00", "40.00", "70.00").next();

        assertThat(sut.due(ready, at(2))).containsExactly(Notice.STARTED, Notice.READY);
        assertThat(sut.due(told(ready, Notice.STARTED, Notice.READY), at(3))).isEmpty();
    }

    //no new maximum for 20 min while heating: a stall, once; 19 min is none
    @Test
    void should_tell_a_stall_after_the_whole_time_without_a_new_maximum() {
        Tracking tracking = told(feed(Tracking.IDLE, "20.00", "30.00", "40.00").next(), Notice.STARTED);
        for (int minute = 3; minute < 22; minute++) {
            tracking = sut.next(tracking, reading(minute, "39.50")).next();
            assertThat(sut.due(tracking, at(minute))).isEmpty();
        }
        tracking = sut.next(tracking, reading(22, "39.50")).next();

        assertThat(sut.due(tracking, at(22))).containsExactly(Notice.STALLED);
        assertThat(sut.due(told(tracking, Notice.STALLED), at(40))).isEmpty();
    }

    //a new maximum, however small, starts the time again
    @Test
    void should_count_a_stall_from_the_last_new_maximum() {
        Tracking tracking = told(feed(Tracking.IDLE, "20.00", "30.00", "40.00").next(), Notice.STARTED);
        for (int minute = 3; minute < 15; minute++) {
            tracking = sut.next(tracking, reading(minute, "39.50")).next();
        }
        tracking = sut.next(tracking, reading(15, "40.01")).next();
        for (int minute = 16; minute < 35; minute++) {
            tracking = sut.next(tracking, reading(minute, "39.50")).next();
            assertThat(sut.due(tracking, at(minute))).isEmpty();
        }

        assertThat(sut.due(sut.next(tracking, reading(35, "39.50")).next(), at(35))).containsExactly(Notice.STALLED);
    }

    //a ready cabin cooling slowly is no stall
    @Test
    void should_never_tell_a_stall_of_a_ready_session() {
        Tracking tracking = told(feed(Tracking.IDLE, "20.00", "40.00", "70.00").next(), Notice.STARTED, Notice.READY);
        for (int minute = 3; minute < 40; minute++) {
            tracking = sut.next(tracking, reading(minute, "68.00")).next();
        }

        assertThat(sut.due(tracking, at(40))).isEmpty();
    }

    //a session reopened after an end by hand keeps what it was told: nothing is repeated
    @Test
    void should_repeat_nothing_of_a_reopened_session() {
        final Tracking ready = told(feed(Tracking.IDLE, "20.00", "40.00", "70.00").next(), Notice.STARTED,
            Notice.READY);
        final Step ended = sut.end(ready, at(3), EndedBy.DASHBOARD);
        final Step reopened = feed(ended.next().stored(ended.changed().withId(7L)), reading(4, "60.00"),
            reading(5, "63.00"));

        assertThat(reopened.changed().told()).containsExactlyInAnyOrder(Notice.STARTED, Notice.READY);
        assertThat(sut.due(reopened.next(), at(5))).isEmpty();
    }

    //what is due after every reading, told at once - the session marked as the tracker does once the broker confirmed
    private List<String> notices(final List<CabinReading> readings) {
        final List<String> told = new ArrayList<>();
        Tracking tracking = Tracking.IDLE;
        for (final CabinReading reading : readings) {
            tracking = sut.next(tracking, reading).next();
            for (final Notice notice : sut.due(tracking, reading.at())) {
                told.add(minute(reading.at()) + " " + notice);
                tracking = told(tracking, notice);
            }
        }
        return told;
    }

    private static Tracking told(final Tracking tracking, final Notice... notices) {
        SaunaSession session = tracking.open();
        for (final Notice notice : notices) {
            session = session.toldOf(notice);
        }
        return tracking.stored(session);
    }

    //the reports of the door are heard before the first reading at or after them, as the lane of the tracker orders them
    private Replay replay(final List<CabinReading> readings, final Instant handEndAt, final List<Instant> door) {
        final Map<Instant, SaunaSession> rows = new LinkedHashMap<>();
        Tracking tracking = Tracking.IDLE;
        Instant lastChange = null;
        boolean handEndDone = handEndAt == null;
        int heard = 0;
        for (final CabinReading reading : readings) {
            while (heard < door.size() && !door.get(heard).isAfter(reading.at())) {
                tracking = tracking.heard(door.get(heard++));
            }
            if (!handEndDone && !reading.at().isBefore(handEndAt)) {
                final Step end = sut.end(tracking, handEndAt, EndedBy.DASHBOARD);
                rows.put(end.changed().startedAt(), end.changed());
                tracking = end.next();
                lastChange = handEndAt;
                handEndDone = true;
            }
            final Step step = sut.next(tracking, reading);
            if (step.changed() != null) {
                rows.put(step.changed().startedAt(), step.changed());
                lastChange = reading.at();
            }
            tracking = step.next();
        }
        return new Replay(new ArrayList<>(rows.values()), lastChange);
    }

    private Step feed(final Tracking from, final String... celsius) {
        final List<CabinReading> readings = new ArrayList<>();
        for (int minute = 0; minute < celsius.length; minute++) {
            readings.add(reading(minute, celsius[minute]));
        }
        return feed(from, readings.toArray(CabinReading[]::new));
    }

    private Step feed(final Tracking from, final CabinReading... readings) {
        Tracking tracking = from;
        Step step = Step.unchanged(from);
        for (final CabinReading reading : readings) {
            step = sut.next(tracking, reading);
            tracking = step.next();
        }
        return step;
    }

    private static CabinReading reading(final int minute, final String celsius) {
        return new CabinReading(new BigDecimal(celsius), at(minute));
    }

    private static Instant at(final int minute) {
        return EVENING.plus(Duration.ofMinutes(minute));
    }

    private static Instant house(final int year, final int month, final int day, final int hour, final int minute) {
        return LocalDateTime.of(year, month, day, hour, minute).atZone(HOUSE).toInstant();
    }

    private static String summary(final SaunaSession session) {
        return "%s %s ready %s peak %s at %s ended %s by %s".formatted(
            minute(session.startedAt()), session.startTemperature(), minute(session.readyAt()),
            session.peakTemperature(), minute(session.peakAt()), minute(session.endedAt()), session.endedBy());
    }

    private static String minute(final Instant at) {
        return at == null ? "-" : MINUTE.format(at.atZone(HOUSE));
    }

    private record Replay(List<SaunaSession> sessions, Instant lastChange) {
    }
}
