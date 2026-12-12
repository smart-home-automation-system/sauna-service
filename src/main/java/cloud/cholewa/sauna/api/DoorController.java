package cloud.cholewa.sauna.api;

import cloud.cholewa.sauna.door.DoorSensor;
import cloud.cholewa.sauna.door.DoorState;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

//The action URLs of the entrance door sensor of the sauna building (HAS-605) under the base path /home/sauna, routed by
//the gateway (/sauna/**, every method, HAS-597). A Gen1 device can only GET its action URL, so this GET has a side
//effect by design - an idempotent report of a state, as the Gen1 rollers report to blinds-service and the Gen1 lights to
//light-service: 204 once the report is taken, 400 for an event other than open or close
@RestController
@RequiredArgsConstructor
public class DoorController {

    private final DoorSensor doorSensor;

    @GetMapping("/events/gen1")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> gen1Action(
        @RequestParam @Pattern(regexp = "open|close", message = "event must be open or close") final String event
    ) {
        return doorSensor.report(DoorState.ofEvent(event));
    }
}
