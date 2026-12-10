package cloud.cholewa.sauna.api;

import cloud.cholewa.sauna.api.model.SessionsReply;
import cloud.cholewa.sauna.api.model.StatisticsReply;
import cloud.cholewa.sauna.session.SessionService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;

import static cloud.cholewa.sauna.api.SaunaController.LOCAL_DATE_TIME;

//The sessions of the sauna (HAS-593) under the base path /home/sauna, for the Sauna view of the dashboard (HAS-599):
//the end by hand - 202 once the open session is closed and stored, 400 UNKNOWN_MEMBER, 409 NO_SESSION, 503
//REGISTRY_UNAVAILABLE - the sessions of a range and the statistics
@RestController
@RequiredArgsConstructor
public class SessionController {

    private final SessionService sessionService;

    @PostMapping("/session/end")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Mono<Void> end(
        @RequestParam @Pattern(regexp = "dashboard", message = "source must be dashboard") final String source,
        @RequestParam @NotBlank @Size(max = 50) final String member
    ) {
        return sessionService.endByHand(member);
    }

    //the sessions started within [from, to), at most 366 days; 400 INVALID_RANGE otherwise
    @GetMapping("/sessions")
    public Mono<SessionsReply> sessions(
        @RequestParam @DateTimeFormat(pattern = LOCAL_DATE_TIME) final LocalDateTime from,
        @RequestParam @DateTimeFormat(pattern = LOCAL_DATE_TIME) final LocalDateTime to
    ) {
        return sessionService.sessions(from, to);
    }

    @GetMapping("/statistics")
    public Mono<StatisticsReply> statistics() {
        return sessionService.statistics();
    }
}
