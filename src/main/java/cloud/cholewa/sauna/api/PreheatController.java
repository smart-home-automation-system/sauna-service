package cloud.cholewa.sauna.api;

import cloud.cholewa.sauna.preheat.PreheatControl;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

//The preheat plug of the vestibule switched by hand from the Sauna view (HAS-595), under the base path /home/sauna: 202
//once the plug took the command (sent once) and the preheat is stored; 400 INVALID_STATE, 400 UNKNOWN_MEMBER, 503
//REGISTRY_UNAVAILABLE, 503 PREHEAT_UNREACHABLE. Its state is in GET /home/sauna
@RestController
@RequiredArgsConstructor
public class PreheatController {

    private final PreheatControl preheatControl;

    @PostMapping("/preheat")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Mono<Void> preheat(
        @RequestParam @NotBlank @Size(max = 10) final String state,
        @RequestParam @Pattern(regexp = "dashboard", message = "source must be dashboard") final String source,
        @RequestParam @NotBlank @Size(max = 50) final String member
    ) {
        return preheatControl.command(state, member);
    }
}
