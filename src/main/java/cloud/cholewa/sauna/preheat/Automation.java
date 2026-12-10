package cloud.cholewa.sauna.preheat;

import java.time.Instant;

/**
 * What the automation of the preheat knows between two passes (HAS-596). Immutable; {@link PreheatRules} gives the next
 * one. In memory only: a restart starts again from {@link #at(Instant)}.
 *
 * @param podStart  when this pod started: a session open at the first pass that started before it is taken as one the
 *                  automation already acted on - it is not switched on again after a restart
 * @param baselined whether the first pass that knew the sessions took them as they stood
 * @param episode   the start of the open session the automation acted on - switched on for it, or found running;
 *                  {@code null} while no session is followed. A reopened session counts again once the end was seen
 * @param held      the on of the episode is held back by the load shedding (or energy-service not answering) - told
 *                  once
 * @param pending   the last command not confirmed by a read of the plug yet; {@code null} while none
 * @param gaveUp    the command given up after {@link PreheatRules#MOST_SENDS} sends - {@link Action#RENEW} or
 *                  {@link Action#END} - not sent again until the plug is seen out of the state that asked for it;
 *                  {@code null} while none
 */
public record Automation(Instant podStart, boolean baselined, Instant episode, boolean held, Pending pending,
                         Action gaveUp) {

    public static Automation at(final Instant podStart) {
        return new Automation(podStart, false, null, false, null, null);
    }

    Automation baselined(final Instant openEpisode) {
        return new Automation(podStart, true, openEpisode, false, pending, gaveUp);
    }

    Automation following(final Instant session, final Pending sent) {
        return new Automation(podStart, baselined, session, false, sent, null);
    }

    Automation idle(final Pending sent) {
        return new Automation(podStart, baselined, null, false, sent, null);
    }

    Automation holding() {
        return new Automation(podStart, baselined, episode, true, null, gaveUp);
    }

    Automation withPending(final Pending sent) {
        return new Automation(podStart, baselined, episode, held, sent, gaveUp);
    }

    Automation givenUp(final Action action) {
        return new Automation(podStart, baselined, episode, held, null, action);
    }

    Automation notGivenUp() {
        return new Automation(podStart, baselined, episode, held, pending, null);
    }

    //what a pass that sends nothing keeps: the decision, without a command to confirm
    Automation unsent() {
        return withPending(null);
    }

    /**
     * A command of the automation not confirmed by a read of the plug yet: sent again after
     * {@link PreheatRules#CONFIRM_AFTER} while the plug does not show it, at most {@link PreheatRules#MOST_SENDS} times.
     *
     * @param action what was sent - {@link Action#START}, {@link Action#RENEW} or {@link Action#END}
     * @param sentAt when it was last sent
     * @param sends  how many times it has been sent
     */
    public record Pending(Action action, Instant sentAt, int sends) {

        Pending again(final Instant at) {
            return new Pending(action, at, sends + 1);
        }
    }
}
