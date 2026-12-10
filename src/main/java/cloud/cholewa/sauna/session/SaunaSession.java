package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.probe.CabinReading;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

/**
 * One session of the sauna (HAS-593) - a row of {@code sauna_session}. Immutable: every change is a new value, written
 * whole by {@link SessionRepository}.
 *
 * @param id               the row; {@code null} until the session is first stored
 * @param startedAt        when the start rule held - the reading that made the rise
 * @param startTemperature the cabin at that reading
 * @param readyAt          the first reading above sauna.session.ready-above; {@code null} while not ready
 * @param peakTemperature  the highest reading of the session
 * @param peakAt           when it was read (the first time)
 * @param endedAt          when the session ended; {@code null} while it is open
 * @param endedBy          what ended it; {@code null} while it is open
 * @param told             what the household was told about it (HAS-594), each once a session - kept when it is
 *                         reopened
 */
public record SaunaSession(
    Long id,
    Instant startedAt,
    BigDecimal startTemperature,
    Instant readyAt,
    BigDecimal peakTemperature,
    Instant peakAt,
    Instant endedAt,
    EndedBy endedBy,
    Set<Notice> told
) {

    public SaunaSession {
        told = Set.copyOf(told);
    }

    //a session the household was told nothing about yet
    public SaunaSession(
        final Long id,
        final Instant startedAt,
        final BigDecimal startTemperature,
        final Instant readyAt,
        final BigDecimal peakTemperature,
        final Instant peakAt,
        final Instant endedAt,
        final EndedBy endedBy
    ) {
        this(id, startedAt, startTemperature, readyAt, peakTemperature, peakAt, endedAt, endedBy, Set.of());
    }

    static SaunaSession started(final CabinReading reading) {
        return new SaunaSession(null, reading.at(), reading.celsius(), null, reading.celsius(), reading.at(), null, null);
    }

    public boolean isReady() {
        return readyAt != null;
    }

    public boolean isOpen() {
        return endedAt == null;
    }

    boolean isSameAs(final SaunaSession other) {
        return other != null && startedAt.equals(other.startedAt);
    }

    SaunaSession withId(final Long newId) {
        return new SaunaSession(newId, startedAt, startTemperature, readyAt, peakTemperature, peakAt, endedAt, endedBy,
            told);
    }

    SaunaSession withPeak(final CabinReading reading) {
        return new SaunaSession(id, startedAt, startTemperature, readyAt, reading.celsius(), reading.at(), endedAt,
            endedBy, told);
    }

    SaunaSession readyAt(final Instant at) {
        return new SaunaSession(id, startedAt, startTemperature, at, peakTemperature, peakAt, endedAt, endedBy, told);
    }

    SaunaSession endedAt(final Instant at, final EndedBy by) {
        return new SaunaSession(id, startedAt, startTemperature, readyAt, peakTemperature, peakAt, at, by, told);
    }

    //the same row open again - its start, its readiness and its peak kept
    SaunaSession reopened() {
        return new SaunaSession(id, startedAt, startTemperature, readyAt, peakTemperature, peakAt, null, null, told);
    }

    public boolean wasTold(final Notice notice) {
        return told.contains(notice);
    }

    //the same session, the household told this too
    SaunaSession toldOf(final Notice notice) {
        final Set<Notice> more = EnumSet.of(notice);
        more.addAll(told);
        return new SaunaSession(id, startedAt, startTemperature, readyAt, peakTemperature, peakAt, endedAt, endedBy,
            more);
    }
}
