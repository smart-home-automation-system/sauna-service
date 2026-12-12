package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.probe.CabinReading;

import java.time.Instant;
import java.util.List;

/**
 * What the rules of the sessions know between two readings (HAS-593). Immutable; {@link SessionRules} gives the next one.
 *
 * @param recent     the readings of the window of the start rule, the oldest first - only those since the last end, so
 *                   a rise is never measured from before an end
 * @param open       the open session; {@code null} while the sauna is idle
 * @param belowSince after ready, since when the cabin has been below sauna.session.end-below without a break;
 *                   {@code null} while it is not
 * @param quietSince while not ready, since when the session has made no progress for the abandoned rule - its last new
 *                   maximum, or its reopening when that came later (a relit fire is given the whole time again);
 *                   {@code null} while idle, and then the peak of the session counts
 * @param rearmable  the last session, ended other than by cooling while the cabin has not yet fallen below
 *                   sauna.session.rearm-below - a rise of the start rule reopens it; {@code null} otherwise
 * @param doorAt     the last report of the entrance door heard since the open session started or was reopened
 *                   (HAS-605); {@code null} while idle and while the door was not heard in it
 */
record Tracking(
    List<CabinReading> recent,
    SaunaSession open,
    Instant belowSince,
    Instant quietSince,
    SaunaSession rearmable,
    Instant doorAt
) {

    static final Tracking IDLE = new Tracking(List.of(), null, null, null, null, null);

    Tracking {
        recent = List.copyOf(recent);
    }

    //the door heard now: kept only while a session is open, the later report kept
    Tracking heard(final Instant at) {
        if (open == null) {
            return this;
        }
        return new Tracking(recent, open, belowSince, quietSince, rearmable,
            doorAt != null && doorAt.isAfter(at) ? doorAt : at);
    }

    //the stored row in place of the session it was written for - an insert gives the row its id
    Tracking stored(final SaunaSession written) {
        return new Tracking(recent,
            written.isSameAs(open) ? written : open,
            belowSince,
            quietSince,
            written.isSameAs(rearmable) ? written : rearmable,
            doorAt);
    }
}
