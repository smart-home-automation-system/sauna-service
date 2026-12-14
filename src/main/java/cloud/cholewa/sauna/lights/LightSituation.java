package cloud.cholewa.sauna.lights;

import cloud.cholewa.sauna.session.EndedBy;
import cloud.cholewa.sauna.session.SaunaSession;

import java.time.Instant;
import java.util.Map;

/**
 * What one pass of the lights of the sauna sees (HAS-606).
 *
 * @param sessionsKnown whether the service knows its sessions - false after a start before the first reading; the
 *                      lights then wait
 * @param session       the open session; {@code null} while the sauna is idle
 * @param ended         the last session ended other than by cooling that a rise may still reopen; {@code null} when
 *                      there is none - an end by the door switches the lights nothing off
 * @param lights        the two lights as light-service reads them - read only while a session is open or the door
 *                      opened; a light not read is {@link LightReading#unknown()}
 * @param at            now
 */
public record LightSituation(
    boolean sessionsKnown,
    SaunaSession session,
    SaunaSession ended,
    Map<Long, LightReading> lights,
    Instant at
) {

    public LightSituation {
        lights = Map.copyOf(lights);
    }

    public LightSituation(
        final boolean sessionsKnown,
        final SaunaSession session,
        final Map<Long, LightReading> lights,
        final Instant at
    ) {
        this(sessionsKnown, session, null, lights, at);
    }

    LightSituation withLights(final Map<Long, LightReading> read) {
        return new LightSituation(sessionsKnown, session, ended, read, at);
    }

    //the session the lights followed ended by the door - nobody may have left (owner, 2026-12-14)
    boolean endedByTheDoor(final Instant episode) {
        return ended != null && ended.startedAt().equals(episode) && ended.endedBy() == EndedBy.DOOR;
    }

    LightReading light(final long id) {
        return lights.getOrDefault(id, LightReading.unknown());
    }
}
