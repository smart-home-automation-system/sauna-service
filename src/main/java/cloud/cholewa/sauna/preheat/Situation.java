package cloud.cholewa.sauna.preheat;

import cloud.cholewa.sauna.energy.LoadShedding;
import cloud.cholewa.sauna.session.SaunaSession;

import java.time.Instant;

/**
 * What one pass of the automation of the preheat sees (HAS-596).
 *
 * @param sessionsKnown whether the service knows its sessions - false after a start before the first reading, and after
 *                      a write of a session that failed; the automation then waits
 * @param session       the open session; {@code null} while the sauna is idle
 * @param preheat       the open preheat; {@code null} while none is open
 * @param plug          the read of the plug of this pass
 * @param shedding      the load shedding of energy-service; {@code null} while not read in this pass
 * @param enabled       the switch of the automation
 * @param at            now
 */
public record Situation(
    boolean sessionsKnown,
    SaunaSession session,
    Preheat preheat,
    PlugReading plug,
    LoadShedding shedding,
    boolean enabled,
    Instant at
) {

    Situation withShedding(final LoadShedding read) {
        return new Situation(sessionsKnown, session, preheat, plug, read, enabled, at);
    }
}
