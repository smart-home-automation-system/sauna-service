package cloud.cholewa.sauna.preheat;

/**
 * What {@link PreheatRules} decided for one pass (HAS-596).
 *
 * @param action what to do now
 * @param next   what the automation knows after it - kept whether the command was taken or not: a command the plug does
 *               not show is sent again by the rules after {@link PreheatRules#CONFIRM_AFTER}
 */
public record Decision(Action action, Automation next) {

    static Decision none(final Automation next) {
        return new Decision(Action.NONE, next);
    }
}
