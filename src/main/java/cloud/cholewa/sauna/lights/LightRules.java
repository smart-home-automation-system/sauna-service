package cloud.cholewa.sauna.lights;

import cloud.cholewa.sauna.config.LightsProperties;
import cloud.cholewa.sauna.lights.LightCommand.Reason;
import cloud.cholewa.sauna.lights.LightMemory.Sent;
import cloud.cholewa.sauna.probe.CabinReading;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The lights of the sauna following the cabin (HAS-606, the look agreed with the owner on 2026-12-14). Pure - every
 * pass gives what it sees, and gets what to send and what to remember.
 * <ul>
 *     <li>The band of the cabin: white below {@code white-below} (40 C), from it a hue every {@code step} (1 C) - the
 *     "aurora", evenly from blue (hue 240) to red (hue 0) at {@code red-from} (80 C) and above, 41 hues; ready (65 C)
 *     falls on yellow-green. Every reading counts at once - the colour follows the cabin within a reading of the probe,
 *     as the cloud scenes did (owner, 2026-12-14, after the session of that evening: two readings in a row of 30 s left
 *     whole bands out while the cabin heated by 4 C a minute). A new band is taken once a reading is {@code hysteresis}
 *     (0.5 C) past the edge of the band shown, so a cabin standing at an edge does not flicker.</li>
 *     <li>White is both lights at 255/255/255 at 100 (owner, 2026-12-14 - the 245/255/254 of the cloud scenes for the
 *     cabin dropped); a hue is the cabin at {@code cabin-brightness} (1) and the vestibule at {@code vestibule-brightness} (100). The
 *     white channel is always 0: both strips are plain RGB.</li>
 *     <li>While a session lasts both lights are kept on in the colour of the band: sent at its start (or the first pass
 *     of the pod in it), at every change of the band, and again every {@code resend-every} (20 min) before the auto_off
 *     of the controllers (30 min) runs out.</li>
 *     <li>A light read off with a change after its last colour by somebody else than this service - a person, the
 *     dashboard, or the auto_off after light-service was away - is left off until the next opening of the door, or until
 *     somebody switches it on again. It never ends the session (owner, 2026-12-14).</li>
 *     <li>The end of the session switches both lights off at once - but an end by the door (HAS-605) sends nothing: it
 *     cannot tell an empty sauna from people sitting quietly, so the auto_off of the controllers ends the lights within
 *     30 min, and an opening of the door lights them again (owner, 2026-12-14).</li>
 *     <li>The entrance door opened: every light not known to be on gets the colour of the band - white before the first
 *     reading - session or not; outside a session the auto_off of the controller ends it. A light held off is released.</li>
 * </ul>
 * Whether the commands leave the service ({@code sauna.lights.automatic}) is not the rules' concern.
 */
@Component
@RequiredArgsConstructor
public class LightRules {

    //the band below the hues
    static final int WHITE = -1;

    private static final int FULL = 100;
    private static final double BLUE = 240;

    private final LightsProperties properties;

    //the band a reading shows: WHITE below white-below, then 0 .. last()
    int bandOf(final BigDecimal celsius) {
        if (celsius.compareTo(properties.whiteBelow()) < 0) {
            return WHITE;
        }
        return Math.min(steps(celsius.subtract(properties.whiteBelow())), last());
    }

    //the band of red, the end of the scale
    int last() {
        return steps(properties.redFrom().subtract(properties.whiteBelow()));
    }

    //the colour a light shows in a band
    LightColor colorOf(final long light, final int band) {
        final boolean cabin = light == properties.cabin();
        if (band == WHITE) {
            return LightColor.of(255, 255, 255, FULL);
        }
        final int brightness = cabin ? properties.cabinBrightness() : properties.vestibuleBrightness();
        final double hue = BLUE - BLUE * band / last();
        return LightColor.of(channel(5, hue), channel(3, hue), channel(1, hue), brightness);
    }

    //a new reading of the cabin counted once and at once; the band shown changes once the reading is past its edges by
    //the hysteresis
    public LightMemory read(final LightMemory memory, final CabinReading reading) {
        if (reading == null || reading.at().equals(memory.readingAt())) {
            return memory;
        }
        final Integer shown = memory.band();
        final int band = shown == null || pastEdges(shown, reading.celsius()) ? bandOf(reading.celsius()) : shown;
        return memory.read(band, reading.at());
    }

    //below the lower edge or above the upper one of the band shown by more than the hysteresis; white has no lower edge,
    //red no upper one
    private boolean pastEdges(final int shown, final BigDecimal celsius) {
        final BigDecimal hysteresis = properties.hysteresis();
        final boolean below = shown != WHITE
            && celsius.compareTo(edge(shown).subtract(hysteresis)) < 0;
        final boolean above = shown != last()
            && celsius.compareTo(edge(shown + 1).add(hysteresis)) >= 0;
        return below || above;
    }

    //where a band starts (C)
    private BigDecimal edge(final int band) {
        return properties.whiteBelow().add(properties.step().multiply(BigDecimal.valueOf(band)));
    }

    //one pass, after the reading of the pass was read
    public LightDecision pass(final LightMemory memory, final LightSituation now) {
        if (!now.sessionsKnown()) {
            return LightDecision.none(memory);
        }
        if (now.session() == null) {
            return ended(memory, now);
        }
        final LightMemory followed = now.session().startedAt().equals(memory.episode())
            ? memory
            : memory.following(now.session().startedAt());
        if (followed.band() == null) {
            return LightDecision.none(followed);
        }
        LightMemory next = followed;
        final List<LightCommand> commands = new ArrayList<>();
        for (final long light : lights()) {
            if (heldNow(next, light, now)) {
                next = next.holding(light);
            } else {
                next = next.releasing(light);
                due(next, light, now).ifPresent(commands::add);
            }
        }
        return new LightDecision(commands, next);
    }

    //the session followed ended: both lights off, but after an end by the door nothing is sent - the door rule cannot
    //tell an empty sauna from people sitting quietly, and the auto_off of the controllers ends the lights within 30 min
    private LightDecision ended(final LightMemory memory, final LightSituation now) {
        if (memory.episode() == null) {
            return LightDecision.none(memory);
        }
        if (now.endedByTheDoor(memory.episode())) {
            return new LightDecision(List.of(), memory.idle());
        }
        return new LightDecision(List.of(LightCommand.off(properties.cabin()), LightCommand.off(properties.vestibule())),
            memory.idle());
    }

    //the door opened: every light not known on lit in the colour of the band, the lights held off released
    public LightDecision door(final LightMemory memory, final LightSituation now) {
        final int band = memory.band() != null ? memory.band() : WHITE;
        final List<LightCommand> commands = new ArrayList<>();
        for (final long light : lights()) {
            if (!now.light(light).knownOn()) {
                commands.add(new LightCommand(light, colorOf(light, band), band, Reason.DOOR));
            }
        }
        return new LightDecision(commands, memory.released());
    }

    List<Long> lights() {
        return List.of(properties.cabin(), properties.vestibule());
    }

    //held while it is not seen on again - a light somebody switched on again is followed again
    private static boolean heldNow(final LightMemory memory, final long light, final LightSituation now) {
        if (memory.held().contains(light)) {
            return !now.light(light).knownOn();
        }
        final Sent sent = memory.sent().get(light);
        return sent != null && now.light(light).switchedOffBySomebodyAfter(sent.at());
    }

    private Optional<LightCommand> due(final LightMemory memory, final long light, final LightSituation now) {
        final int band = memory.band();
        final Sent sent = memory.sent().get(light);
        final Reason reason;
        if (sent == null) {
            reason = Reason.SESSION;
        } else if (sent.band() != band) {
            reason = Reason.BAND;
        } else if (!now.at().isBefore(sent.at().plus(properties.resendEvery()))) {
            reason = Reason.RESEND;
        } else {
            return Optional.empty();
        }
        return Optional.of(new LightCommand(light, colorOf(light, band), band, reason));
    }

    private int steps(final BigDecimal span) {
        return span.divide(properties.step(), 0, RoundingMode.FLOOR).intValue();
    }

    //one channel of the hue at full saturation and value - n 5 red, 3 green, 1 blue
    private static int channel(final int n, final double hue) {
        final double k = (n + hue / 60) % 6;
        return (int) Math.round(255 * (1 - Math.clamp(Math.min(k, 4 - k), 0.0, 1.0)));
    }
}
