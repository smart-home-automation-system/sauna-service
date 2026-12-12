package cloud.cholewa.sauna.door;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Arrays;

//The entrance door of the sauna building as its sensor reports it (HAS-605): the event of its action URL
//(GET /home/sauna/events/gen1?event=open|close) and the state kept - the column state of sauna_door_event and the state
//of the door in GET /home/sauna
@Getter
@RequiredArgsConstructor
public enum DoorState {

    OPEN("open", "open"),
    CLOSED("close", "closed");

    private final String event;
    private final String value;

    //the event of the action URL; the controller lets only open and close through
    public static DoorState ofEvent(final String event) {
        return Arrays.stream(values())
            .filter(state -> state.event.equals(event))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown event of the door " + event));
    }

    static DoorState of(final String value) {
        return Arrays.stream(values())
            .filter(state -> state.value.equals(value))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("Unknown state of the door " + value));
    }
}
