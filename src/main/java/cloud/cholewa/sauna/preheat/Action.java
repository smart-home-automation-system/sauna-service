package cloud.cholewa.sauna.preheat;

/**
 * What the automation of the preheat does in one pass (HAS-596), decided by {@link PreheatRules}.
 */
public enum Action {

    //nothing to do in this pass
    NONE,
    //an on is due: decide again with the load shedding of energy-service read
    READ_ENERGY,
    //the start of a session: an on with the safety timer, and a preheat of the session opened unless one is open
    START,
    //the safety timer renewed while the session lasts: an on with a fresh timer, nothing stored
    RENEW,
    //the on of a start the plug did not confirm, sent again
    RESEND_ON,
    //the end of a session: an off, then the open preheat ended with its session
    END,
    //the end of a session with the plug already off: the open preheat ended with its session, no command
    CLOSE,
    //the off of an end the plug did not confirm, sent again
    RESEND_OFF,
    //a command the plug never confirmed is not sent again - told in the log
    GIVE_UP;

    //an on with the safety timer
    boolean switchesOn() {
        return this == START || this == RENEW || this == RESEND_ON;
    }

    boolean switchesOff() {
        return this == END || this == RESEND_OFF;
    }
}
