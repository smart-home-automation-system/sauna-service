package cloud.cholewa.sauna.lights;

import java.time.Instant;

/**
 * A light of the sauna as light-service reads it (HAS-606, {@code GET /home/light/{id}}): only what the rules of the
 * lights judge. What light-service leaves out, or a read that failed, is {@code null} - never off.
 *
 * @param on        whether the light is on
 * @param source    who made its last change - {@code sauna} for this service, {@code dashboard}, {@code external} ...
 * @param changedAt when it changed last
 */
public record LightReading(Boolean on, String source, Instant changedAt) {

    static final String SAUNA = "sauna";

    public static LightReading unknown() {
        return new LightReading(null, null, null);
    }

    boolean knownOff() {
        return Boolean.FALSE.equals(on);
    }

    boolean knownOn() {
        return Boolean.TRUE.equals(on);
    }

    //switched off after that moment by somebody else than this service - a person, or the auto_off of the controller
    boolean switchedOffBySomebodyAfter(final Instant moment) {
        return knownOff() && changedAt != null && changedAt.isAfter(moment) && !SAUNA.equals(source);
    }
}
