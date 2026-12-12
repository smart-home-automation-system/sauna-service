package cloud.cholewa.sauna.api;

import cloud.cholewa.sauna.config.ExceptionHandlerConfig;
import cloud.cholewa.sauna.door.DoorSensor;
import cloud.cholewa.sauna.door.DoorState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

//The action URLs of the entrance door sensor (HAS-605): a GET with a side effect by design, 204 for open and close, 400
//for anything else. A WebFluxTest slice does not apply spring.webflux.base-path, so the paths are those below /home/sauna
@WebFluxTest(DoorController.class)
@ActiveProfiles("test")
@Import(ExceptionHandlerConfig.class)
class DoorControllerTest {

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private DoorSensor doorSensor;

    @Test
    void should_take_an_opening() {
        when(doorSensor.report(any())).thenReturn(Mono.empty());

        webTestClient.get().uri("/events/gen1?event=open")
            .exchange()
            .expectStatus().isNoContent()
            .expectBody().isEmpty();

        verify(doorSensor).report(DoorState.OPEN);
    }

    @Test
    void should_take_a_closing() {
        when(doorSensor.report(any())).thenReturn(Mono.empty());

        webTestClient.get().uri("/events/gen1?event=close")
            .exchange()
            .expectStatus().isNoContent();

        verify(doorSensor).report(DoorState.CLOSED);
    }

    //the state is not an event: "closed" is refused like any other word, and so is no event at all
    @Test
    void should_refuse_an_event_other_than_open_or_close() {
        webTestClient.get().uri("/events/gen1?event=closed").exchange().expectStatus().isBadRequest();
        webTestClient.get().uri("/events/gen1?event=dark").exchange().expectStatus().isBadRequest();
        webTestClient.get().uri("/events/gen1").exchange().expectStatus().isBadRequest();

        verifyNoInteractions(doorSensor);
    }
}
