package cloud.cholewa.sauna.api;

import cloud.cholewa.sauna.api.model.AutomationRequest;
import cloud.cholewa.sauna.api.model.SaunaReply;
import cloud.cholewa.sauna.preheat.PreheatControl;
import cloud.cholewa.sauna.service.SaunaService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.Optional;

//The preheat plug of the vestibule switched by hand from the Sauna view (HAS-595), under the base path /home/sauna: 202
//once the plug took the command (sent once) and the preheat is stored; 400 INVALID_STATE, 400 UNKNOWN_MEMBER, 503
//REGISTRY_UNAVAILABLE, 503 PREHEAT_UNREACHABLE. Its state is in GET /home/sauna. Since HAS-596 the switch of its
//automation
@RestController
@RequiredArgsConstructor
public class PreheatController {

    private final PreheatControl preheatControl;
    private final SaunaService saunaService;

    @PostMapping("/preheat")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Mono<Void> preheat(
        @RequestParam @NotBlank @Size(max = 10) final String state,
        @RequestParam @Pattern(regexp = "dashboard", message = "source must be dashboard") final String source,
        @RequestParam @NotBlank @Size(max = 50) final String member
    ) {
        return preheatControl.command(state, member);
    }

    //the switch of the automation (HAS-596), {"enabled": true|false} - 400 INVALID_AUTOMATION without it; answers the
    //automation as it stands after the switch
    @PutMapping("/preheat/automation")
    public Mono<SaunaReply.Automation> automation(@RequestBody(required = false) final AutomationRequest request) {
        return saunaService.automation(Optional.ofNullable(request).map(AutomationRequest::enabled).orElse(null));
    }
}
