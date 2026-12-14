package cloud.cholewa.sauna.lights;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * What the lights of the sauna know between two passes (HAS-606), in memory from the start of the pod - a restart
 * lights a session open at the moment again and forgets a light switched off by hand.
 *
 * @param band      the band of the cabin shown, taken past the hysteresis of its edges; {@code null} before the first
 *                  reading
 * @param readingAt the time of the reading last taken - one reading is counted once
 * @param episode   the start of the session the lights follow; {@code null} while none is followed
 * @param sent      the last colour each light took, in this episode or for the door
 * @param held      the lights switched off by somebody during the episode - left off until the door opens or somebody
 *                  switches them on again
 */
public record LightMemory(
    Integer band,
    Instant readingAt,
    Instant episode,
    Map<Long, Sent> sent,
    Set<Long> held
) {

    public LightMemory {
        sent = Map.copyOf(sent);
        held = Set.copyOf(held);
    }

    public static LightMemory initial() {
        return new LightMemory(null, null, null, Map.of(), Set.of());
    }

    LightMemory read(final int newBand, final Instant at) {
        return new LightMemory(newBand, at, episode, sent, held);
    }

    //a session not followed yet: nothing sent in it, nothing held
    LightMemory following(final Instant session) {
        return new LightMemory(band, readingAt, session, Map.of(), Set.of());
    }

    LightMemory idle() {
        return new LightMemory(band, readingAt, null, Map.of(), Set.of());
    }

    LightMemory holding(final long light) {
        final Set<Long> more = new HashSet<>(held);
        more.add(light);
        return new LightMemory(band, readingAt, episode, sent, more);
    }

    LightMemory releasing(final long light) {
        if (!held.contains(light)) {
            return this;
        }
        final Set<Long> fewer = new HashSet<>(held);
        fewer.remove(light);
        return new LightMemory(band, readingAt, episode, sent, fewer);
    }

    LightMemory released() {
        return new LightMemory(band, readingAt, episode, sent, Set.of());
    }

    public LightMemory sentTo(final long light, final Sent command) {
        final Map<Long, Sent> more = new HashMap<>(sent);
        more.put(light, command);
        return new LightMemory(band, readingAt, episode, more, held);
    }

    /**
     * A colour a light took.
     *
     * @param at   when it was sent
     * @param band the band it shows
     */
    public record Sent(Instant at, int band) {
    }
}
