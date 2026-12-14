package cloud.cholewa.sauna.lights;

import cloud.cholewa.commons.error.DownstreamErrors;
import cloud.cholewa.commons.error.model.DownstreamError;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * The two lights of the sauna through light-service over k8s DNS (HAS-606) - light-service >= 0.16.0, which takes the
 * command source {@code sauna} (HAS-604). A read ({@code GET /home/light/{id}}) never fails: a failed call, no body or
 * what light-service leaves out is not known, never off. A command ({@code POST /home/light/{id}/color} or
 * {@code POST /home/light/{id}?turn=off}, {@code source=sauna}) is sent once; a refusal fails it with the status alone,
 * what light-service said goes to the log.
 */
@Slf4j
@Component
public class LightClient {

    private static final String SOURCE = "sauna";

    private final WebClient lightServiceWebClient;
    private final Clock clock;

    public LightClient(@Qualifier("lightServiceWebClient") final WebClient lightServiceWebClient, final Clock clock) {
        this.lightServiceWebClient = lightServiceWebClient;
        this.clock = clock;
    }

    public Mono<LightReading> read(final long light) {
        return lightServiceWebClient
            .get()
            .uri("/home/light/{id}", light)
            .retrieve()
            .onStatus(HttpStatusCode::isError, LightClient::refused)
            .bodyToMono(LightView.class)
            .map(this::reading)
            .defaultIfEmpty(LightReading.unknown())
            .onErrorResume(failure -> notRead(light, failure));
    }

    public Mono<Void> send(final LightCommand command) {
        return command.switchesOff() ? off(command.light()) : color(command.light(), command.color());
    }

    private Mono<Void> color(final long light, final LightColor color) {
        return lightServiceWebClient
            .post()
            .uri(uri -> uri.path("/home/light/{id}/color").queryParam("source", SOURCE).build(light))
            .bodyValue(color)
            .retrieve()
            .onStatus(HttpStatusCode::isError, LightClient::failed)
            .toBodilessEntity()
            .then();
    }

    private Mono<Void> off(final long light) {
        return lightServiceWebClient
            .post()
            .uri(uri -> uri.path("/home/light/{id}").queryParam("turn", "off").queryParam("source", SOURCE).build(light))
            .retrieve()
            .onStatus(HttpStatusCode::isError, LightClient::failed)
            .toBodilessEntity()
            .then();
    }

    //light-service answers its wall-clock time of the house
    private LightReading reading(final LightView view) {
        return new LightReading(view.on(), view.source(),
            view.changedAt() != null ? view.changedAt().atZone(clock.getZone()).toInstant() : null);
    }

    private static Mono<IllegalStateException> failed(final ClientResponse response) {
        return DownstreamErrors.read(response)
            .map(LightClient::logged);
    }

    //a refused read, logged once by notRead with what light-service said
    private static Mono<IllegalStateException> refused(final ClientResponse response) {
        return DownstreamErrors.read(response)
            .map(error -> new IllegalStateException("light-service answered " + error.status().value() + ": "
                + error.errors()));
    }

    private static IllegalStateException logged(final DownstreamError error) {
        log.warn("light-service answered {} to a light of the sauna: {}", error.status().value(), error.errors());
        return new IllegalStateException("light-service answered " + error.status().value());
    }

    private static Mono<LightReading> notRead(final long light, final Throwable failure) {
        log.warn("The light {} of the sauna could not be read from light-service: {}", light, failure.getMessage());
        return Mono.just(LightReading.unknown());
    }

    //a light in a read of light-service, only what this service reads of it
    record LightView(Boolean on, String source, LocalDateTime changedAt) {
    }
}
