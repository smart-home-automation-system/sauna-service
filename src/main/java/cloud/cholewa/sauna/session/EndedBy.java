package cloud.cholewa.sauna.session;

import java.util.Arrays;

/**
 * What ended a session of the sauna (HAS-593) - the column {@code ended_by} of {@code sauna_session} and the field
 * {@code endedBy} of the sessions read, by its {@link #value()}. {@link #DASHBOARD}, {@link #DOOR} (since HAS-605),
 * {@link #COOLED} and {@link #ABANDONED} are given today; the cabin light switched off by somebody ({@link #LIGHTS},
 * HAS-606) comes later and is in the check of the table already.
 */
public enum EndedBy {

    //the button "end the session" on the Sauna view
    DASHBOARD("dashboard"),
    //the cabin light switched off by somebody, after ready (HAS-606)
    LIGHTS("lights"),
    //after ready, the entrance door silent for sauna.session.door-silent and no new maximum in that time (HAS-605)
    DOOR("door"),
    //after ready, the cabin below sauna.session.end-below for sauna.session.end-after
    COOLED("cooled"),
    //never ready, no new maximum for sauna.session.abandoned-after
    ABANDONED("abandoned");

    private final String value;

    EndedBy(final String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    static EndedBy of(final String value) {
        return Arrays.stream(values())
            .filter(endedBy -> endedBy.value.equals(value))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown end of a session: " + value));
    }
}
