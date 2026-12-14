package cloud.cholewa.sauna.lights;

import java.util.List;

/**
 * What {@link LightRules} decided for one pass or one opening of the door (HAS-606).
 *
 * @param commands what to send, in this order
 * @param next     what the lights know after it - without the colours sent: a colour counts as taken only once
 *                 light-service took it, so one refused is sent again with the next pass
 */
public record LightDecision(List<LightCommand> commands, LightMemory next) {

    public LightDecision {
        commands = List.copyOf(commands);
    }

    static LightDecision none(final LightMemory next) {
        return new LightDecision(List.of(), next);
    }
}
