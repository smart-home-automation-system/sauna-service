package cloud.cholewa.sauna.energy;

import cloud.cholewa.commons.error.DownstreamErrors;
import cloud.cholewa.commons.error.model.DownstreamError;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * The load shedding of energy-service over k8s DNS (HAS-596): {@code GET /home/energy/status}, only its
 * {@code shedding} read, as aircon-service reads it. Read only when the automation of the preheat is about to switch the
 * heater on. What a failing energy-service says goes to the log; a failed call, no body or a body without the load
 * shedding is the load shedding not known - never off. Never fails.
 */
@Slf4j
@Component
public class EnergyClient {

    private final WebClient energyServiceWebClient;

    public EnergyClient(@Qualifier("energyServiceWebClient") final WebClient energyServiceWebClient) {
        this.energyServiceWebClient = energyServiceWebClient;
    }

    public Mono<LoadShedding> shedding() {
        return energyServiceWebClient
            .get()
            .uri("/home/energy/status")
            .retrieve()
            .onStatus(HttpStatusCode::isError, EnergyClient::failed)
            .bodyToMono(EnergyStatus.class)
            .mapNotNull(EnergyStatus::shedding)
            .defaultIfEmpty(LoadShedding.unknown())
            .onErrorResume(EnergyClient::notRead);
    }

    private static Mono<IllegalStateException> failed(final ClientResponse response) {
        return DownstreamErrors.read(response)
            .map(EnergyClient::logged);
    }

    private static IllegalStateException logged(final DownstreamError error) {
        log.warn("energy-service answered {} to the read of the status: {}", error.status().value(), error.errors());
        return new IllegalStateException("energy-service answered " + error.status().value());
    }

    private static Mono<LoadShedding> notRead(final Throwable failure) {
        log.warn("The load shedding of energy-service could not be read, the preheat is not switched on by itself: {}",
            failure.getMessage());
        return Mono.just(LoadShedding.unknown());
    }

    //the answer of GET /home/energy/status, only what this service reads of it
    record EnergyStatus(LoadShedding shedding) {
    }
}
