package cloud.cholewa.sauna.lights;

import cloud.cholewa.sauna.session.SaunaSession;

import java.time.Instant;
import java.util.Map;

/**
 * What one pass of the lights of the sauna sees (HAS-606).
 *
 * @param sessionsKnown whether the service knows its sessions - false after a start before the first reading; the
 *                      lights then wait
 * @param session       the open session; {@code null} while the sauna is idle
 * @param lights        the two lights as light-service reads them - read only while a session is open or the door
 *                      opened; a light not read is {@link LightReading#unknown()}
 * @param at            now
 */
public record LightSituation(
    boolean sessionsKnown,
    SaunaSession session,
    Map<Long, LightReading> lights,
    Instant at
) {

    public LightSituation {
        lights = Map.copyOf(lights);
    }

    LightSituation withLights(final Map<Long, LightReading> read) {
        return new LightSituation(sessionsKnown, session, read, at);
    }

    LightReading light(final long id) {
        return lights.getOrDefault(id, LightReading.unknown());
    }
}
