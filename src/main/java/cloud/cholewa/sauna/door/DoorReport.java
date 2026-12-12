package cloud.cholewa.sauna.door;

import java.time.Instant;

/**
 * One report of the entrance door of the sauna building (HAS-605) - a row of {@code sauna_door_event}.
 *
 * @param state what the sensor reported
 * @param at    when the service received it - the action URL of a Gen1 sensor carries no time
 */
public record DoorReport(DoorState state, Instant at) {
}
