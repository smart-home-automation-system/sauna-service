package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.config.SessionProperties;
import cloud.cholewa.sauna.probe.CabinReading;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The rules that read the sessions of the sauna from the cabin temperature (HAS-593, epic HAS-588) - pure, no I/O: a
 * wood stove has no meter. The numbers are {@link SessionProperties}.
 * <ul>
 *     <li>start - a rise of start-rise within start-within, measured from the readings since the last end;</li>
 *     <li>ready - the first reading above ready-above;</li>
 *     <li>the end by cooling - after ready, below end-below for end-after without a break, ended when that is decided
 *     (7.12: below 62 C from 22:57, ended 23:07);</li>
 *     <li>abandoned - a session never ready ends after abandoned-after without a new maximum, counted from its reopening
 *     when that came later;</li>
 *     <li>an end from outside (the dashboard today, the lights and the door later) closes the open session at once; while
 *     the cabin has not fallen below rearm-below since, a rise of the start rule reopens that same session - the cabin
 *     is still hot - and below it a rise is a new session. An end by cooling is never reopened.</li>
 * </ul>
 * What the household is still to be told of the open session (HAS-594) is {@link #due(Tracking, Instant)}.
 */
@Component
@RequiredArgsConstructor
public class SessionRules {

    private final SessionProperties properties;

    Step next(final Tracking tracking, final CabinReading reading) {
        final List<CabinReading> recent = window(tracking.recent(), reading);
        final SaunaSession rearmable = stillRearmable(tracking.rearmable(), reading);

        if (tracking.open() != null) {
            return progress(new Tracking(recent, tracking.open(), tracking.belowSince(), tracking.quietSince(),
                rearmable), reading);
        }
        if (!rises(recent, reading)) {
            return Step.unchanged(new Tracking(recent, null, null, null, rearmable));
        }
        //a reopened session gets the whole time of the abandoned rule again from the rise that reopened it
        final SaunaSession session = rearmable != null ? rearmable.reopened() : SaunaSession.started(reading);
        final Step step = progress(new Tracking(recent, session, null, reading.at(), null), reading);
        return step.changed() != null ? step : new Step(step.next(), session);
    }

    //what the household is still to be told of the open session at this time, in the order it is told (HAS-594): the
    //start; then ready, or - heating and not ready - a stall once no new maximum came for stalled-after (counted, like
    //the abandoned rule, from a reopening when later - after a restart from the peak alone, the time of a reopening is
    //not stored; accepted). Each once a session: what was told is left out
    List<Notice> due(final Tracking tracking, final Instant at) {
        final SaunaSession open = tracking.open();
        if (open == null) {
            return List.of();
        }
        final List<Notice> due = new ArrayList<>();
        if (!open.wasTold(Notice.STARTED)) {
            due.add(Notice.STARTED);
        }
        if (open.isReady() && !open.wasTold(Notice.READY)) {
            due.add(Notice.READY);
        }
        if (!open.isReady() && !open.wasTold(Notice.STALLED)
            && lasted(laterOf(tracking.quietSince(), open.peakAt()), at, properties.stalledAfter())) {
            due.add(Notice.STALLED);
        }
        return List.copyOf(due);
    }

    //the open session closed now by something outside the cabin; an empty step (no change) without an open session
    Step end(final Tracking tracking, final Instant at, final EndedBy by) {
        if (tracking.open() == null) {
            return Step.unchanged(tracking);
        }
        return ended(tracking.open().endedAt(at, by));
    }

    //what is known after a start of the pod: the open session and the last one that may be reopened, read from the
    //database, and the stored readings since the last end within the windows of the rules - below end-below since the
    //first of the trailing readings below it
    Tracking restore(final SaunaSession open, final SaunaSession rearmable, final List<CabinReading> readings) {
        final List<CabinReading> ordered = readings.stream().sorted(Comparator.comparing(CabinReading::at)).toList();
        final Instant belowSince = open != null && open.isReady() ? belowSince(ordered) : null;
        final List<CabinReading> recent = ordered.isEmpty()
            ? List.of()
            : window(ordered.subList(0, ordered.size() - 1), ordered.getLast());
        return new Tracking(recent, open, belowSince, null, open != null ? null : rearmable);
    }

    private Step progress(final Tracking tracking, final CabinReading reading) {
        final SaunaSession before = tracking.open();
        final SaunaSession session = readyIfAbove(peakIfHigher(before, reading), reading);

        if (session.isReady()) {
            final Instant belowSince = below(reading) ? firstOf(tracking.belowSince(), reading.at()) : null;
            return belowSince != null && lasted(belowSince, reading.at(), properties.endAfter())
                ? ended(session.endedAt(reading.at(), EndedBy.COOLED))
                : changed(new Tracking(tracking.recent(), session, belowSince, null, tracking.rearmable()), before,
                    session);
        }
        final Instant quietSince = laterOf(tracking.quietSince(), session.peakAt());
        return lasted(quietSince, reading.at(), properties.abandonedAfter())
            ? ended(session.endedAt(reading.at(), EndedBy.ABANDONED))
            : changed(new Tracking(tracking.recent(), session, null, quietSince, tracking.rearmable()), before,
                session);
    }

    //the readings window starts again at an end: a rise is measured only from what came after it
    private static Step ended(final SaunaSession session) {
        final SaunaSession rearmable = session.endedBy() == EndedBy.COOLED ? null : session;
        return new Step(new Tracking(List.of(), null, null, null, rearmable), session);
    }

    private static Instant laterOf(final Instant one, final Instant other) {
        return one != null && one.isAfter(other) ? one : other;
    }

    private static Step changed(final Tracking next, final SaunaSession before, final SaunaSession after) {
        return new Step(next, after.equals(before) ? null : after);
    }

    private static SaunaSession peakIfHigher(final SaunaSession session, final CabinReading reading) {
        return reading.celsius().compareTo(session.peakTemperature()) > 0 ? session.withPeak(reading) : session;
    }

    private SaunaSession readyIfAbove(final SaunaSession session, final CabinReading reading) {
        return !session.isReady() && reading.celsius().compareTo(properties.readyAbove()) > 0
            ? session.readyAt(reading.at())
            : session;
    }

    private List<CabinReading> window(final List<CabinReading> recent, final CabinReading reading) {
        final Instant since = reading.at().minus(properties.startWithin());
        final List<CabinReading> window = new ArrayList<>(recent.stream()
            .filter(earlier -> !earlier.at().isBefore(since))
            .toList());
        window.add(reading);
        return window;
    }

    //the window holds the reading itself
    private boolean rises(final List<CabinReading> window, final CabinReading reading) {
        return window.stream()
            .map(CabinReading::celsius)
            .min(Comparator.naturalOrder())
            .map(lowest -> reading.celsius().subtract(lowest).compareTo(properties.startRise()) >= 0)
            .orElse(false);
    }

    private SaunaSession stillRearmable(final SaunaSession rearmable, final CabinReading reading) {
        return rearmable != null && reading.celsius().compareTo(properties.rearmBelow()) >= 0 ? rearmable : null;
    }

    private Instant belowSince(final List<CabinReading> ordered) {
        Instant since = null;
        for (final CabinReading reading : ordered) {
            since = below(reading) ? firstOf(since, reading.at()) : null;
        }
        return since;
    }

    private boolean below(final CabinReading reading) {
        return reading.celsius().compareTo(properties.endBelow()) < 0;
    }

    private static Instant firstOf(final Instant since, final Instant at) {
        return since != null ? since : at;
    }

    private static boolean lasted(final Instant since, final Instant at, final Duration duration) {
        return !at.isBefore(since.plus(duration));
    }
}
