package cloud.cholewa.sauna.session;

import cloud.cholewa.home.model.HouseholdEvent;

/**
 * What the household is told about a session of the sauna (HAS-594) - each once a session, in the household category
 * worded by notification-service 0.20.0. The flags of sauna_session (V4) say which of them were told, so neither a
 * restart nor a reopened session repeats one. Nothing is told when a session ends.
 */
public enum Notice {

    //the start rule held - the stove was lit
    STARTED(HouseholdEvent.SAUNA_STARTED),
    //the first reading above sauna.session.ready-above
    READY(HouseholdEvent.SAUNA_READY),
    //heating and not ready, no new maximum for sauna.session.stalled-after - add wood or check the door
    STALLED(HouseholdEvent.SAUNA_HEATING_STALLED);

    private final HouseholdEvent event;

    Notice(final HouseholdEvent event) {
        this.event = event;
    }

    public HouseholdEvent event() {
        return event;
    }
}
