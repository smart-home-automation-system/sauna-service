package cloud.cholewa.sauna.api;

import cloud.cholewa.sauna.api.model.SessionsReply;
import cloud.cholewa.sauna.api.model.StatisticsReply;
import cloud.cholewa.sauna.api.model.StatisticsReply.Figures;
import cloud.cholewa.sauna.config.ExceptionHandlerConfig;
import cloud.cholewa.sauna.error.InvalidRangeException;
import cloud.cholewa.sauna.error.NoSessionException;
import cloud.cholewa.sauna.error.RegistryUnavailableException;
import cloud.cholewa.sauna.error.UnknownMemberException;
import cloud.cholewa.sauna.session.SessionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

//The sessions of the sauna (HAS-593): the end by hand with its codes, the sessions of a range and the statistics as the
//dashboard will read them (HAS-599). A WebFluxTest slice does not apply spring.webflux.base-path, so the paths are those
//below /home/sauna
@WebFluxTest(SessionController.class)
@ActiveProfiles("test")
@Import(ExceptionHandlerConfig.class)
class SessionControllerTest {

    private static final LocalDateTime EVENING = LocalDateTime.of(2026, 12, 7, 19, 22, 43);

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private SessionService sessionService;

    @Test
    void should_accept_an_end_by_hand() {
        when(sessionService.endByHand("Krzysztof")).thenReturn(Mono.empty());

        webTestClient.post().uri("/session/end?source=dashboard&member=Krzysztof")
            .exchange()
            .expectStatus().isAccepted();

        verify(sessionService).endByHand("Krzysztof");
    }

    @Test
    void should_answer_409_without_an_open_session() {
        when(sessionService.endByHand(any())).thenReturn(Mono.error(new NoSessionException()));

        webTestClient.post().uri("/session/end?source=dashboard&member=Krzysztof")
            .exchange()
            .expectStatus().isEqualTo(409)
            .expectBody().jsonPath("$.errors[0].code").isEqualTo("NO_SESSION");
    }

    @Test
    void should_answer_400_for_a_member_the_registry_does_not_know() {
        when(sessionService.endByHand(any())).thenReturn(Mono.error(new UnknownMemberException("Nobody")));

        webTestClient.post().uri("/session/end?source=dashboard&member=Nobody")
            .exchange()
            .expectStatus().isBadRequest()
            .expectBody().jsonPath("$.errors[0].code").isEqualTo("UNKNOWN_MEMBER");
    }

    @Test
    void should_answer_503_when_the_registry_cannot_be_read() {
        when(sessionService.endByHand(any())).thenReturn(Mono.error(new RegistryUnavailableException()));

        webTestClient.post().uri("/session/end?source=dashboard&member=Krzysztof")
            .exchange()
            .expectStatus().isEqualTo(503)
            .expectBody().jsonPath("$.errors[0].code").isEqualTo("REGISTRY_UNAVAILABLE");
    }

    @Test
    void should_refuse_an_end_from_another_source_or_without_a_member() {
        webTestClient.post().uri("/session/end?source=lights&member=Krzysztof").exchange().expectStatus().isBadRequest();
        webTestClient.post().uri("/session/end?source=dashboard&member=").exchange().expectStatus().isBadRequest();
        webTestClient.post().uri("/session/end?source=dashboard").exchange().expectStatus().isBadRequest();

        verifyNoInteractions(sessionService);
    }

    //an open session leaves out its end; a session never ready its readyAt
    @Test
    void should_answer_the_sessions_of_a_range() {
        when(sessionService.sessions(LocalDateTime.of(2026, 12, 1, 0, 0), LocalDateTime.of(2027, 1, 1, 0, 0)))
            .thenReturn(Mono.just(new SessionsReply(LocalDateTime.of(2026, 12, 1, 0, 0),
                LocalDateTime.of(2027, 1, 1, 0, 0), List.of(
                new SessionsReply.Session(EVENING, new BigDecimal("2.31"), EVENING.plusMinutes(22),
                    new BigDecimal("107.94"), EVENING.plusMinutes(110), EVENING.plusMinutes(225), "cooled"),
                new SessionsReply.Session(EVENING.plusDays(1), new BigDecimal("3.00"), null, new BigDecimal("40.00"),
                    EVENING.plusDays(1).plusMinutes(5), null, null)))));

        webTestClient.get().uri("/sessions?from=2026-12-01T00:00:00&to=2027-01-01T00:00:00")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"from": "2026-12-01T00:00:00", "to": "2027-01-01T00:00:00", "sessions": [
                  {"startedAt": "2026-12-07T19:22:43", "startTemperature": 2.31, "readyAt": "2026-12-07T19:44:43",
                   "peak": 107.94, "peakAt": "2026-12-07T21:12:43", "endedAt": "2026-12-07T23:07:43",
                   "endedBy": "cooled"},
                  {"startedAt": "2026-12-08T19:22:43", "startTemperature": 3.00, "peak": 40.00,
                   "peakAt": "2026-12-08T19:27:43"}]}
                """, true);
    }

    @Test
    void should_answer_400_with_the_code_for_a_refused_range_of_sessions() {
        when(sessionService.sessions(any(), any()))
            .thenReturn(Mono.error(new InvalidRangeException("The range must not be longer than 366 days")));

        webTestClient.get().uri("/sessions?from=2026-01-01T00:00:00&to=2028-01-01T00:00:00")
            .exchange()
            .expectStatus().isBadRequest()
            .expectBody().jsonPath("$.errors[0].code").isEqualTo("INVALID_RANGE");
    }

    @Test
    void should_answer_the_statistics() {
        when(sessionService.statistics()).thenReturn(Mono.just(new StatisticsReply(
            List.of(new Figures("2026-12", 3, 1800L, 6600L, new BigDecimal("56.83"), new BigDecimal("100.00"))),
            new Figures(null, 3, 1800L, 6600L, new BigDecimal("56.83"), new BigDecimal("100.00")))));

        webTestClient.get().uri("/statistics")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"months": [{"month": "2026-12", "sessions": 3, "averageSecondsToReady": 1800, "averageSeconds": 6600,
                             "averagePeak": 56.83, "highestPeak": 100.00}],
                 "total": {"sessions": 3, "averageSecondsToReady": 1800, "averageSeconds": 6600, "averagePeak": 56.83,
                           "highestPeak": 100.00}}
                """, true);
    }

    @Test
    void should_answer_statistics_without_any_session() {
        when(sessionService.statistics()).thenReturn(Mono.just(
            new StatisticsReply(List.of(), new Figures(null, 0, null, null, null, null))));

        webTestClient.get().uri("/statistics")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"months": [], "total": {"sessions": 0}}
                """, true);
    }
}
