package cloud.cholewa.sauna.lights;

/**
 * One command of the lights of the sauna (HAS-606), sent through light-service with {@code source=sauna}.
 *
 * @param light  the light in the registry
 * @param color  the colour it is switched on in; {@code null} for an off
 * @param band   the band of the cabin the colour shows ({@link LightRules#WHITE} below the hues); unused for an off
 * @param reason why it is sent - for the log
 */
public record LightCommand(long light, LightColor color, int band, Reason reason) {

    static LightCommand off(final long light) {
        return new LightCommand(light, null, LightRules.WHITE, Reason.END);
    }

    public boolean switchesOff() {
        return color == null;
    }

    public enum Reason {
        //the light of a session not lit by this pod yet - its start, a restart
        SESSION,
        //the cabin moved to another band
        BAND,
        //sent again while the session lasts, before the auto_off of the controller runs out
        RESEND,
        //the entrance door opened while the light was not on
        DOOR,
        //the end of the session
        END
    }
}
