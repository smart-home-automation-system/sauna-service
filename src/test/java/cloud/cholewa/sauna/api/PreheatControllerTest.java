package cloud.cholewa.sauna.api;

import cloud.cholewa.sauna.api.model.SaunaReply;
import cloud.cholewa.sauna.config.ExceptionHandlerConfig;
import cloud.cholewa.sauna.error.InvalidAutomationException;
import cloud.cholewa.sauna.error.InvalidStateException;
import cloud.cholewa.sauna.error.PreheatUnreachableException;
import cloud.cholewa.sauna.error.RegistryUnavailableException;
import cloud.cholewa.sauna.error.UnknownMemberException;
import cloud.cholewa.sauna.preheat.PreheatControl;
import cloud.cholewa.sauna.service.SaunaService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

//The preheat plug switched by hand (HAS-595): 202 and the codes the dashboard words. A WebFluxTest slice does not apply
//spring.webflux.base-path, so the paths are those below /home/sauna
@WebFluxTest(PreheatController.class)
@ActiveProfiles("test")
@Import(ExceptionHandlerConfig.class)
class PreheatControllerTest {

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private PreheatControl preheatControl;

    @MockitoBean
    private SaunaService saunaService;

    //HAS-596: the switch of the automation, answered as it stands after the store
    @Test
    void should_set_the_switch_of_the_automation() {
        when(saunaService.automation(false)).thenReturn(Mono.just(new SaunaReply.Automation(false, true)));

        webTestClient.put().uri("/preheat/automation")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue("{\"enabled\": false}")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"enabled": false, "automatic": true}
                """, true);
    }

    @Test
    void should_answer_400_for_a_switch_without_its_value() {
        when(saunaService.automation(null)).thenReturn(Mono.error(new InvalidAutomationException()));

        webTestClient.put().uri("/preheat/automation")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue("{}")
            .exchange()
            .expectStatus().isBadRequest()
            .expectBody().jsonPath("$.errors[0].code").isEqualTo("INVALID_AUTOMATION");
    }

    @Test
    void should_answer_400_for_a_switch_without_a_body() {
        when(saunaService.automation(null)).thenReturn(Mono.error(new InvalidAutomationException()));

        webTestClient.put().uri("/preheat/automation")
            .exchange()
            .expectStatus().isBadRequest()
            .expectBody().jsonPath("$.errors[0].code").isEqualTo("INVALID_AUTOMATION");
    }

    @Test
    void should_accept_a_command() {
        when(preheatControl.command("on", "Krzysztof")).thenReturn(Mono.empty());

        webTestClient.post().uri("/preheat?state=on&source=dashboard&member=Krzysztof")
            .exchange()
            .expectStatus().isAccepted();

        verify(preheatControl).command("on", "Krzysztof");
    }

    @Test
    void should_answer_400_for_a_state_other_than_on_or_off() {
        when(preheatControl.command(any(), any())).thenReturn(Mono.error(new InvalidStateException()));

        webTestClient.post().uri("/preheat?state=toggle&source=dashboard&member=Krzysztof")
            .exchange()
            .expectStatus().isBadRequest()
            .expectBody().jsonPath("$.errors[0].code").isEqualTo("INVALID_STATE");
    }

    @Test
    void should_answer_400_for_an_unknown_member() {
        when(preheatControl.command(any(), any())).thenReturn(Mono.error(new UnknownMemberException("Nobody")));

        webTestClient.post().uri("/preheat?state=on&source=dashboard&member=Nobody")
            .exchange()
            .expectStatus().isBadRequest()
            .expectBody().jsonPath("$.errors[0].code").isEqualTo("UNKNOWN_MEMBER");
    }

    @Test
    void should_answer_503_when_the_registry_cannot_be_read() {
        when(preheatControl.command(any(), any())).thenReturn(Mono.error(new RegistryUnavailableException()));

        webTestClient.post().uri("/preheat?state=on&source=dashboard&member=Krzysztof")
            .exchange()
            .expectStatus().isEqualTo(503)
            .expectBody().jsonPath("$.errors[0].code").isEqualTo("REGISTRY_UNAVAILABLE");
    }

    @Test
    void should_answer_503_when_the_plug_does_not_take_the_command() {
        when(preheatControl.command(any(), any())).thenReturn(Mono.error(new PreheatUnreachableException()));

        webTestClient.post().uri("/preheat?state=off&source=dashboard&member=Krzysztof")
            .exchange()
            .expectStatus().isEqualTo(503)
            .expectBody().jsonPath("$.errors[0].code").isEqualTo("PREHEAT_UNREACHABLE");
    }

    @Test
    void should_refuse_a_command_from_another_source_or_without_a_member() {
        webTestClient.post().uri("/preheat?state=on&source=session&member=Krzysztof").exchange()
            .expectStatus().isBadRequest();
        webTestClient.post().uri("/preheat?state=on&source=dashboard&member=").exchange()
            .expectStatus().isBadRequest();
        webTestClient.post().uri("/preheat?source=dashboard&member=Krzysztof").exchange()
            .expectStatus().isBadRequest();

        verifyNoInteractions(preheatControl);
    }
}
