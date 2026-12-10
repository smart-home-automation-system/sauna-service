package cloud.cholewa.sauna.preheat;

import cloud.cholewa.sauna.config.PreheatProperties;
import cloud.cholewa.sauna.preheat.Automation.Pending;
import cloud.cholewa.sauna.session.SaunaSession;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * The automation of the preheat (HAS-596): the plug of the vestibule follows the sessions of the sauna. Pure - every
 * pass of the plug gives what it sees, and gets what to do and what to remember.
 * <ul>
 *     <li>On at the start of a session, and at a session reopened after its end was seen - unless the switch of the
 *     automation is off, the load shedding of energy-service is on or not known (energy-service not answering), or the
 *     plug does not answer (tried again with the next pass). A preheat already running (switched on by hand) is kept as
 *     it is.</li>
 *     <li>While the session lasts the safety timer of the plug is renewed: an on with a fresh timer once less than
 *     {@code safety-off - renew-every} of it is left (every hour), or at once on a plug running with no timer (the load
 *     shedding gives it back without one).</li>
 *     <li>Off at the end of the session, whatever ended it: the open preheat - of the session, or by hand during it -
 *     ends with it. A preheat of a session found open with no session open (the end missed by a restart) ends too.</li>
 *     <li>A command is sent once and never repeated blind: one the next read of the plug does not show is sent again
 *     after {@link #CONFIRM_AFTER}, at most {@link #MOST_SENDS} times in all; a renewal or an off given up is not
 *     tried again until the plug is seen out of the state that asked for it.</li>
 *     <li>After a start of the pod the sessions are taken as they stand: a session open at the first pass that started
 *     before the pod is not switched on again - its preheat may have been switched off by hand.</li>
 * </ul>
 * Whether the commands leave the service ({@code sauna.preheat.automatic}) is not the rules' concern.
 */
@Component
@RequiredArgsConstructor
public class PreheatRules {

    static final Duration CONFIRM_AFTER = Duration.ofMinutes(1);
    static final int MOST_SENDS = 3;

    private final PreheatProperties properties;

    public Decision decide(final Automation automation, final Situation now) {
        if (!now.sessionsKnown()) {
            return Decision.none(automation);
        }
        final Automation known = automation.baselined() ? automation : baseline(automation, now);
        return now.session() != null ? whileOpen(known, now) : whileIdle(known, now);
    }

    //a session open at the first pass is one acted on when its preheat is open or it started before the pod
    private static Automation baseline(final Automation automation, final Situation now) {
        final SaunaSession open = now.session();
        final boolean actedOn = open != null
            && (now.preheat() != null || open.startedAt().isBefore(automation.podStart()));
        return automation.baselined(actedOn ? open.startedAt() : null);
    }

    private Decision whileOpen(final Automation automation, final Situation now) {
        final Pending pending = automation.pending();
        if (pending != null && pending.action() != Action.END) {
            return pending(automation, now);
        }
        //the off of the last end is not followed into a new session
        final Automation fresh = automation.withPending(null);
        if (!now.session().startedAt().equals(fresh.episode())) {
            return start(fresh, now);
        }
        if (!renewDue(now)) {
            return Decision.none(fresh.gaveUp() == Action.RENEW ? fresh.notGivenUp() : fresh);
        }
        if (now.enabled() && fresh.gaveUp() != Action.RENEW) {
            return new Decision(Action.RENEW, fresh.withPending(new Pending(Action.RENEW, now.at(), 1)));
        }
        return Decision.none(fresh);
    }

    private static Decision start(final Automation automation, final Situation now) {
        final Instant session = now.session().startedAt();
        if (!now.enabled() || !now.plug().reachable()) {
            return Decision.none(automation);
        }
        if (now.preheat() != null && now.plug().isOn()) {
            return Decision.none(automation.following(session, null));
        }
        if (now.shedding() == null) {
            return new Decision(Action.READ_ENERGY, automation);
        }
        if (!now.shedding().knownOff()) {
            return Decision.none(automation.holding());
        }
        return new Decision(Action.START, automation.following(session, new Pending(Action.START, now.at(), 1)));
    }

    private Decision whileIdle(final Automation automation, final Situation now) {
        final Pending pending = automation.pending();
        if (pending != null && pending.action() == Action.END) {
            return pending(automation, now);
        }
        //an on of a session that is gone is not followed
        final Automation fresh = automation.withPending(null);
        final boolean endDue = fresh.episode() != null
            || (now.preheat() != null && now.preheat().reason() == PreheatReason.SESSION);
        if (!endDue) {
            return Decision.none(fresh.idle(null));
        }
        if (!now.plug().reachable() || (now.plug().isOn() && fresh.gaveUp() == Action.END)) {
            return Decision.none(fresh);
        }
        if (now.plug().isOn()) {
            return new Decision(Action.END, fresh.idle(new Pending(Action.END, now.at(), 1)));
        }
        return new Decision(now.preheat() != null ? Action.CLOSE : Action.NONE, fresh.idle(null));
    }

    //a command not shown by the plug yet: confirmed, waited for, sent again or given up
    private Decision pending(final Automation automation, final Situation now) {
        final Pending pending = automation.pending();
        if (confirmed(pending, now)) {
            return Decision.none(automation.withPending(null));
        }
        if (!now.plug().reachable() || now.at().isBefore(pending.sentAt().plus(CONFIRM_AFTER))) {
            return Decision.none(automation);
        }
        if (pending.sends() >= MOST_SENDS) {
            return new Decision(Action.GIVE_UP, automation.givenUp(pending.action()));
        }
        return switch (pending.action()) {
            case START -> resendOn(automation, now);
            case RENEW -> now.enabled()
                ? new Decision(Action.RENEW, automation.withPending(pending.again(now.at())))
                : Decision.none(automation.withPending(null));
            default -> new Decision(Action.RESEND_OFF, automation.withPending(pending.again(now.at())));
        };
    }

    private static Decision resendOn(final Automation automation, final Situation now) {
        if (!now.enabled()) {
            return Decision.none(automation.withPending(null));
        }
        if (now.shedding() == null) {
            return new Decision(Action.READ_ENERGY, automation);
        }
        if (!now.shedding().knownOff()) {
            return Decision.none(automation.holding());
        }
        return new Decision(Action.RESEND_ON, automation.withPending(automation.pending().again(now.at())));
    }

    private boolean confirmed(final Pending pending, final Situation now) {
        final PlugReading plug = now.plug();
        if (!plug.reachable()) {
            return false;
        }
        return switch (pending.action()) {
            case START -> plug.isOn();
            case RENEW -> plug.isOn() && !renewDue(now);
            default -> !plug.isOn();
        };
    }

    //a plug on whose timer runs out within safety-off - renew-every, or runs none
    private boolean renewDue(final Situation now) {
        final PlugReading plug = now.plug();
        return plug.reachable()
            && plug.isOn()
            && (plug.safetyOffAt() == null
                || plug.safetyOffAt().isBefore(now.at().plus(properties.safetyOff().minus(properties.renewEvery()))));
    }
}
