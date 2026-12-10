package cloud.cholewa.sauna.preheat;

import cloud.cholewa.sauna.config.PreheatProperties;
import cloud.cholewa.sauna.energy.LoadShedding;
import cloud.cholewa.sauna.preheat.Automation.Pending;
import cloud.cholewa.sauna.session.SaunaSession;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

//The automation of the preheat (HAS-596) on made-up passes; the recorded sessions are PreheatReplayTest's
class PreheatRulesTest {

    //19:00 in Warsaw
    private static final Instant POD_START = Instant.parse("2026-12-10T18:00:00Z");
    private static final Instant SESSION_START = POD_START.plus(Duration.ofMinutes(30));
    private static final Duration SAFETY = Duration.ofMinutes(135);

    private static final LoadShedding OFF = new LoadShedding(false);
    private static final LoadShedding SHEDDING = new LoadShedding(true);

    //the values of application.yaml
    private final PreheatRules sut = new PreheatRules(new PreheatProperties("192.0.2.43", Duration.ofHours(2), SAFETY,
        Duration.ofHours(1), true));

    private final Automation idle = Automation.at(POD_START).baselined(null);

    @Test
    void should_wait_while_the_sessions_are_not_known() {
        final Automation fresh = Automation.at(POD_START);

        final Decision decision = sut.decide(fresh, new Situation(false, null, null, off(POD_START), null, true,
            POD_START));

        assertThat(decision).isEqualTo(new Decision(Action.NONE, fresh));
    }

    @Test
    void should_ask_for_the_load_shedding_before_an_on() {
        final Decision decision = sut.decide(idle, open(null, off(SESSION_START), null, SESSION_START));

        assertThat(decision).isEqualTo(new Decision(Action.READ_ENERGY, idle));
    }

    @Test
    void should_switch_on_at_the_start_of_a_session() {
        final Decision decision = sut.decide(idle, open(null, off(SESSION_START), OFF, SESSION_START));

        assertThat(decision.action()).isEqualTo(Action.START);
        assertThat(decision.next().episode()).isEqualTo(SESSION_START);
        assertThat(decision.next().pending()).isEqualTo(new Pending(Action.START, SESSION_START, 1));
    }

    //DoD: never switched on during the load shedding of energy-service, nor while it is not known
    @Test
    void should_not_switch_on_during_the_load_shedding_or_while_it_is_not_known() {
        final Decision shedding = sut.decide(idle, open(null, off(SESSION_START), SHEDDING, SESSION_START));
        final Decision unknown = sut.decide(idle, open(null, off(SESSION_START), LoadShedding.unknown(),
            SESSION_START));

        assertThat(shedding.action()).isEqualTo(Action.NONE);
        assertThat(shedding.next().held()).isTrue();
        assertThat(shedding.next().episode()).isNull();
        assertThat(unknown.action()).isEqualTo(Action.NONE);
        assertThat(unknown.next().held()).isTrue();
    }

    //the on held back is sent once the load shedding is over
    @Test
    void should_switch_on_once_the_load_shedding_is_over() {
        final Automation held = sut.decide(idle, open(null, off(SESSION_START), SHEDDING, SESSION_START)).next();
        final Instant later = SESSION_START.plus(Duration.ofMinutes(20));

        final Decision decision = sut.decide(held, open(null, off(later), OFF, later));

        assertThat(decision.action()).isEqualTo(Action.START);
        assertThat(decision.next().held()).isFalse();
    }

    @Test
    void should_not_switch_on_with_the_switch_off() {
        final Decision decision = sut.decide(idle, new Situation(true, session(), null, off(SESSION_START), OFF, false,
            SESSION_START));

        assertThat(decision).isEqualTo(new Decision(Action.NONE, idle));
    }

    @Test
    void should_wait_for_a_plug_that_does_not_answer() {
        final Decision decision = sut.decide(idle, open(null, PlugReading.unreachable(SESSION_START), OFF,
            SESSION_START));

        assertThat(decision).isEqualTo(new Decision(Action.NONE, idle));
    }

    //a preheat switched on by hand before the session runs on as it is
    @Test
    void should_keep_a_preheat_by_hand_running_at_the_start() {
        final Preheat byHand = new Preheat(7L, POD_START.plusSeconds(60), PreheatReason.MANUAL, "Krzysztof");

        final Decision decision = sut.decide(idle, open(byHand, on(SESSION_START, SESSION_START.plus(SAFETY)), null,
            SESSION_START));

        assertThat(decision.action()).isEqualTo(Action.NONE);
        assertThat(decision.next().episode()).isEqualTo(SESSION_START);
    }

    @Test
    void should_take_the_on_as_confirmed_once_the_plug_shows_it() {
        final Automation started = started();
        final Instant next = SESSION_START.plusSeconds(30);

        final Decision decision = sut.decide(started, running(on(next, SESSION_START.plus(SAFETY)), next));

        assertThat(decision).isEqualTo(new Decision(Action.NONE, started.withPending(null)));
    }

    //DoD: an on the next read does not confirm is sent again after 1 min - never at once
    @Test
    void should_send_an_unconfirmed_on_again_after_a_minute() {
        final Automation started = started();
        final Instant soon = SESSION_START.plusSeconds(30);
        final Instant minute = SESSION_START.plusSeconds(60);

        assertThat(sut.decide(started, open(preheat(), off(soon), OFF, soon)).action()).isEqualTo(Action.NONE);
        final Decision again = sut.decide(started, open(preheat(), off(minute), OFF, minute));

        assertThat(again.action()).isEqualTo(Action.RESEND_ON);
        assertThat(again.next().pending()).isEqualTo(new Pending(Action.START, minute, 2));
    }

    @Test
    void should_give_up_after_three_sends() {
        final Automation thrice = started().withPending(new Pending(Action.START, SESSION_START, 3));
        final Instant minute = SESSION_START.plusSeconds(60);

        final Decision decision = sut.decide(thrice, open(preheat(), off(minute), OFF, minute));

        assertThat(decision.action()).isEqualTo(Action.GIVE_UP);
        assertThat(decision.next().pending()).isNull();
    }

    //the safety timer renewed every hour while the session lasts: once less than 1 h 15 min of it is left
    @Test
    void should_renew_the_safety_timer_every_hour() {
        final Automation following = started().withPending(null);
        final Instant before = SESSION_START.plus(Duration.ofMinutes(59));
        final Instant hour = SESSION_START.plus(Duration.ofMinutes(60)).plusSeconds(1);
        final Instant safetyOff = SESSION_START.plus(SAFETY);

        assertThat(sut.decide(following, running(on(before, safetyOff), before)).action())
            .isEqualTo(Action.NONE);
        final Decision renewal = sut.decide(following, running(on(hour, safetyOff), hour));

        assertThat(renewal.action()).isEqualTo(Action.RENEW);
        assertThat(renewal.next().pending()).isEqualTo(new Pending(Action.RENEW, hour, 1));
    }

    //the load shedding gives the plug back without a timer: renewed at once
    @Test
    void should_renew_at_once_a_plug_running_with_no_timer() {
        final Instant later = SESSION_START.plus(Duration.ofMinutes(10));

        final Decision decision = sut.decide(started().withPending(null), running(on(later, null), later));

        assertThat(decision.action()).isEqualTo(Action.RENEW);
    }

    //a plug switched off by its button during the session is not switched on again
    @Test
    void should_neither_renew_nor_switch_on_again_a_plug_off_during_the_session() {
        final Instant later = SESSION_START.plus(Duration.ofMinutes(90));

        final Decision decision = sut.decide(started().withPending(null), open(preheat(), off(later), OFF, later));

        assertThat(decision.action()).isEqualTo(Action.NONE);
    }

    @Test
    void should_switch_off_at_the_end_of_the_session() {
        final Instant end = SESSION_START.plus(Duration.ofHours(3));

        final Decision decision = sut.decide(started().withPending(null), idle(preheat(), on(end, end.plusSeconds(60)),
            end));

        assertThat(decision.action()).isEqualTo(Action.END);
        assertThat(decision.next().episode()).isNull();
        assertThat(decision.next().pending()).isEqualTo(new Pending(Action.END, end, 1));
    }

    //whatever ended the session, a preheat by hand during it included
    @Test
    void should_end_a_preheat_by_hand_with_the_session() {
        final Instant end = SESSION_START.plus(Duration.ofHours(3));
        final Preheat byHand = new Preheat(7L, SESSION_START.plusSeconds(600), PreheatReason.MANUAL, "Krzysztof");

        assertThat(sut.decide(started().withPending(null), idle(byHand, on(end, end.plusSeconds(60)), end)).action())
            .isEqualTo(Action.END);
    }

    @Test
    void should_close_the_preheat_of_a_plug_already_off() {
        final Instant end = SESSION_START.plus(Duration.ofHours(3));

        final Decision decision = sut.decide(started().withPending(null), idle(preheat(), off(end), end));

        assertThat(decision).isEqualTo(new Decision(Action.CLOSE, started().withPending(null).idle(null)));
    }

    //the end of a session missed by a restart: its preheat found open with no session
    @Test
    void should_end_a_preheat_of_a_session_found_open_with_no_session() {
        final Instant later = POD_START.plusSeconds(15);

        final Decision decision = sut.decide(Automation.at(POD_START), idle(preheat(), on(later, null), later));

        assertThat(decision.action()).isEqualTo(Action.END);
    }

    @Test
    void should_leave_a_preheat_by_hand_with_no_session_to_its_own_end() {
        final Preheat byHand = new Preheat(7L, POD_START, PreheatReason.MANUAL, "Krzysztof");

        assertThat(sut.decide(idle, idle(byHand, on(POD_START, null), POD_START)).action()).isEqualTo(Action.NONE);
    }

    @Test
    void should_send_an_unconfirmed_off_again_after_a_minute() {
        final Instant end = SESSION_START.plus(Duration.ofHours(3));
        final Automation ended = started().withPending(null).idle(new Pending(Action.END, end, 1));
        final Instant minute = end.plusSeconds(60);

        final Decision decision = sut.decide(ended, idle(null, on(minute, null), minute));

        assertThat(decision.action()).isEqualTo(Action.RESEND_OFF);
        assertThat(decision.next().pending()).isEqualTo(new Pending(Action.END, minute, 2));
    }

    //after a restart a session that started before the pod is not switched on again - its preheat may have been switched
    //off by hand
    @Test
    void should_not_switch_on_a_session_older_than_the_pod() {
        final SaunaSession older = new SaunaSession(4L, POD_START.minusSeconds(600), new BigDecimal("12.00"), null,
            new BigDecimal("40.00"), POD_START, null, null);
        final Instant now = POD_START.plusSeconds(15);

        final Decision decision = sut.decide(Automation.at(POD_START),
            new Situation(true, older, null, off(now), OFF, true, now));

        assertThat(decision.action()).isEqualTo(Action.NONE);
        assertThat(decision.next().episode()).isEqualTo(older.startedAt());
    }

    @Test
    void should_switch_on_a_session_that_started_after_the_pod_at_the_first_pass() {
        assertThat(sut.decide(Automation.at(POD_START), open(null, off(SESSION_START), OFF, SESSION_START)).action())
            .isEqualTo(Action.START);
    }

    //a session reopened after its end was seen is switched on again
    @Test
    void should_switch_on_a_reopened_session() {
        final Instant end = SESSION_START.plus(Duration.ofHours(2));
        final Automation ended = sut.decide(started().withPending(null), idle(null, off(end), end)).next();
        final Instant reopened = end.plus(Duration.ofMinutes(10));

        assertThat(sut.decide(ended, open(null, off(reopened), OFF, reopened)).action()).isEqualTo(Action.START);
    }

    //an off given up is not sent again while the plug stays on; once seen off the end closes the preheat
    @Test
    void should_not_send_an_off_given_up_again_while_the_plug_stays_on() {
        final Instant end = SESSION_START.plus(Duration.ofHours(3));
        final Automation thrice = started().withPending(null).idle(new Pending(Action.END, end, 3));
        final Instant minute = end.plusSeconds(60);

        final Decision givenUp = sut.decide(thrice, idle(preheat(), on(minute, null), minute));
        final Instant later = minute.plusSeconds(30);
        final Decision after = sut.decide(givenUp.next(), idle(preheat(), on(later, null), later));
        final Decision seenOff = sut.decide(after.next(), idle(preheat(), off(later), later));

        assertThat(givenUp.action()).isEqualTo(Action.GIVE_UP);
        assertThat(givenUp.next().gaveUp()).isEqualTo(Action.END);
        assertThat(after.action()).isEqualTo(Action.NONE);
        assertThat(seenOff.action()).isEqualTo(Action.CLOSE);
    }

    //a renewal given up is not sent again until the plug shows a timer that needs none
    @Test
    void should_not_renew_again_after_giving_up_until_the_timer_is_seen() {
        final Instant later = SESSION_START.plus(Duration.ofMinutes(10));
        final Automation thrice = started().withPending(new Pending(Action.RENEW, later, 3));
        final Instant minute = later.plusSeconds(60);

        final Decision givenUp = sut.decide(thrice, running(on(minute, null), minute));
        final Instant next = minute.plusSeconds(30);
        final Decision after = sut.decide(givenUp.next(), running(on(next, null), next));
        final Decision timerSeen = sut.decide(after.next(), running(on(next, next.plus(SAFETY)), next));

        assertThat(givenUp.action()).isEqualTo(Action.GIVE_UP);
        assertThat(after.action()).isEqualTo(Action.NONE);
        assertThat(timerSeen.next().gaveUp()).isNull();
    }

    //the hold of the load shedding ends with its session: the next one is told held again
    @Test
    void should_forget_the_hold_once_the_session_is_over() {
        final Automation held = sut.decide(idle, open(null, off(SESSION_START), SHEDDING, SESSION_START)).next();
        final Instant end = SESSION_START.plus(Duration.ofHours(1));

        final Decision over = sut.decide(held, idle(null, off(end), end));

        assertThat(held.held()).isTrue();
        assertThat(over.next().held()).isFalse();
    }

    private Automation started() {
        return sut.decide(idle, open(null, off(SESSION_START), OFF, SESSION_START)).next();
    }

    private static Situation open(final Preheat preheat, final PlugReading plug, final LoadShedding shedding,
                                  final Instant at) {
        return new Situation(true, session(), preheat, plug, shedding, true, at);
    }

    //the session followed, its preheat open
    private static Situation running(final PlugReading plug, final Instant at) {
        return new Situation(true, session(), preheat(), plug, null, true, at);
    }

    private static Situation idle(final Preheat preheat, final PlugReading plug, final Instant at) {
        return new Situation(true, null, preheat, plug, null, true, at);
    }

    private static SaunaSession session() {
        return new SaunaSession(4L, SESSION_START, new BigDecimal("2.31"), null, new BigDecimal("40.00"),
            SESSION_START.plusSeconds(600), null, null);
    }

    private static Preheat preheat() {
        return new Preheat(9L, SESSION_START, PreheatReason.SESSION, null);
    }

    private static PlugReading off(final Instant at) {
        return new PlugReading(true, false, new BigDecimal("0.0"), null, at);
    }

    private static PlugReading on(final Instant at, final Instant safetyOffAt) {
        return new PlugReading(true, true, new BigDecimal("1845.2"), safetyOffAt, at);
    }

}
