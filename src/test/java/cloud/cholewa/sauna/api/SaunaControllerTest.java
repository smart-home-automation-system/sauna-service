package cloud.cholewa.sauna.api;

import cloud.cholewa.sauna.api.model.SaunaReply;
import cloud.cholewa.sauna.api.model.TemperatureHistoryReply;
import cloud.cholewa.sauna.api.model.TemperatureHistoryReply.Point;
import cloud.cholewa.sauna.config.ExceptionHandlerConfig;
import cloud.cholewa.sauna.error.InvalidRangeException;
import cloud.cholewa.sauna.history.TemperatureHistoryService;
import cloud.cholewa.sauna.history.TemperatureSeries;
import cloud.cholewa.sauna.service.SaunaService;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

//The reads of the sauna (HAS-592): the JSON the dashboard will read (HAS-599) and the 400 of a refused range with its
//code. A WebFluxTest slice does not apply spring.webflux.base-path, so the paths are those below /home/sauna
@WebFluxTest(SaunaController.class)
@ActiveProfiles("test")
@Import(ExceptionHandlerConfig.class)
class SaunaControllerTest {

    private static final LocalDateTime EVENING = LocalDateTime.of(2026, 12, 9, 18, 0);

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private SaunaService saunaService;
    @MockitoBean
    private TemperatureHistoryService historyService;

    @Test
    void should_answer_the_temperature_of_the_cabin() {
        when(saunaService.state()).thenReturn(Mono.just(
            new SaunaReply(new BigDecimal("64.13"), LocalDateTime.of(2026, 12, 9, 20, 0, 15), false, null, null, null,
                null)));

        webTestClient.get().uri("/")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"temperature": 64.13, "measuredAt": "2026-12-09T20:00:15", "stale": false}
                """, true);
    }

    //a value not known is left out, never sent as a default
    @Test
    void should_leave_out_what_is_not_known() {
        when(saunaService.state()).thenReturn(Mono.just(new SaunaReply(null, null, true, null, null, null, null)));

        webTestClient.get().uri("/")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"stale": true}
                """, true);
    }

    //HAS-605: the entrance door as it last reported
    @Test
    void should_answer_the_door() {
        when(saunaService.state()).thenReturn(Mono.just(new SaunaReply(null, null, true, null, null,
            new SaunaReply.Door("closed", LocalDateTime.of(2026, 12, 7, 21, 18, 8)), null)));

        webTestClient.get().uri("/")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"stale": true, "door": {"state": "closed", "changedAt": "2026-12-07T21:18:08"}}
                """, true);
    }

    //HAS-593: the open session, readyAt left out while heating
    @Test
    void should_answer_the_open_session() {
        when(saunaService.state()).thenReturn(Mono.just(new SaunaReply(new BigDecimal("41.00"),
            LocalDateTime.of(2026, 12, 9, 20, 0, 15), false, new SaunaReply.Session("heating",
            LocalDateTime.of(2026, 12, 9, 19, 22, 43), null, new BigDecimal("41.25"), null), null, null, null)));

        webTestClient.get().uri("/")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"temperature": 41.00, "measuredAt": "2026-12-09T20:00:15", "stale": false,
                 "session": {"state": "heating", "startedAt": "2026-12-09T19:22:43", "peak": 41.25}}
                """, true);
    }

    //HAS-602: the forecast of the readiness of a heating session, the field the dashboard reads
    @Test
    void should_answer_the_forecast_of_the_readiness() {
        when(saunaService.state()).thenReturn(Mono.just(new SaunaReply(new BigDecimal("41.00"),
            LocalDateTime.of(2026, 12, 9, 20, 0, 15), false, new SaunaReply.Session("heating",
            LocalDateTime.of(2026, 12, 9, 19, 22, 43), null, new BigDecimal("41.25"),
            LocalDateTime.of(2026, 12, 9, 20, 12, 3)), null, null, null)));

        webTestClient.get().uri("/")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"temperature": 41.00, "measuredAt": "2026-12-09T20:00:15", "stale": false,
                 "session": {"state": "heating", "startedAt": "2026-12-09T19:22:43", "peak": 41.25,
                             "readyForecastAt": "2026-12-09T20:12:03"}}
                """, true);
    }

    //HAS-595: the preheat plug always there; what is not known is left out
    @Test
    void should_answer_the_preheat_plug() {
        when(saunaService.state()).thenReturn(Mono.just(new SaunaReply(null, null, true, null,
            new SaunaReply.Preheat(true, true, new BigDecimal("1845.2"), LocalDateTime.of(2026, 12, 9, 22, 5),
                LocalDateTime.of(2026, 12, 9, 19, 50), "manual", LocalDateTime.of(2026, 12, 9, 21, 50), new SaunaReply.Automation(true, false)), null, null)));

        webTestClient.get().uri("/")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"stale": true,
                 "preheat": {"reachable": true, "on": true, "power": 1845.2, "safetyOffAt": "2026-12-09T22:05:00",
                             "since": "2026-12-09T19:50:00", "reason": "manual", "endsAt": "2026-12-09T21:50:00",
                             "automation": {"enabled": true, "automatic": false}}}
                """, true);
    }

    @Test
    void should_answer_a_plug_that_does_not_answer_as_not_reachable_only() {
        when(saunaService.state()).thenReturn(Mono.just(new SaunaReply(null, null, true, null,
            new SaunaReply.Preheat(false, null, null, null, null, null, null, new SaunaReply.Automation(null, false)), null, null)));

        webTestClient.get().uri("/")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"stale": true, "preheat": {"reachable": false, "automation": {"automatic": false}}}
                """, true);
    }

    @Test
    void should_answer_the_history_of_a_range() {
        when(historyService.history(TemperatureSeries.CABIN, EVENING, EVENING.plusHours(6)))
            .thenReturn(Mono.just(new TemperatureHistoryReply(EVENING, EVENING.plusHours(6), 60, List.of(
                new Point(EVENING, new BigDecimal("61.58"), new BigDecimal("61.00"), new BigDecimal("62.25"))))));

        webTestClient.get().uri("/temperature/history?from=2026-12-09T18:00:00&to=2026-12-10T00:00:00")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"from": "2026-12-09T18:00:00", "to": "2026-12-10T00:00:00", "bucketSeconds": 60,
                 "points": [{"at": "2026-12-09T18:00:00", "avg": 61.58, "min": 61.00, "max": 62.25}]}
                """, true);
    }

    //the code is the wire contract the dashboard words; the reason travels as details
    @Test
    void should_answer_400_with_the_code_for_a_refused_range() {
        when(historyService.history(eq(TemperatureSeries.CABIN), any(), any()))
            .thenReturn(Mono.error(new InvalidRangeException("from must be before to")));

        webTestClient.get().uri("/temperature/history?from=2026-12-09T18:00:00&to=2026-12-09T18:00:00")
            .exchange()
            .expectStatus().isBadRequest()
            .expectBody()
            .jsonPath("$.errors[0].code").isEqualTo("INVALID_RANGE")
            .jsonPath("$.errors[0].message").isEqualTo("Invalid range")
            .jsonPath("$.errors[0].details").isEqualTo("from must be before to");
    }

    @Test
    void should_answer_400_for_a_date_time_it_cannot_read() {
        webTestClient.get().uri("/temperature/history?from=2026-12-09&to=2026-12-10T00:00:00")
            .exchange()
            .expectStatus().isBadRequest();

        verifyNoInteractions(historyService);
    }

    @Test
    void should_pass_the_range_as_it_was_asked() {
        when(historyService.history(eq(TemperatureSeries.CABIN), any(), any())).thenReturn(Mono.empty());

        webTestClient.get().uri("/temperature/history?from=2026-12-09T18:00:00&to=2026-12-09T23:30:00")
            .exchange();

        verify(historyService).history(TemperatureSeries.CABIN, EVENING, LocalDateTime.of(2026, 12, 9, 23, 30));
    }

    //the vestibule (HAS-603) with its reading, its time and whether it is stale
    @Test
    void should_answer_the_temperature_of_the_vestibule() {
        when(saunaService.state()).thenReturn(Mono.just(new SaunaReply(null, null, true, null, null, null,
            new SaunaReply.Vestibule(new BigDecimal("9.90"), LocalDateTime.of(2026, 12, 21, 9, 20, 31), false))));

        webTestClient.get().uri("/")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"stale": true,
                 "vestibule": {"temperature": 9.90, "measuredAt": "2026-12-21T09:20:31", "stale": false}}
                """, true);
    }

    //the history of the vestibule (HAS-603): the shape and the rules of the cabin, its own series
    @Test
    void should_answer_the_history_of_the_vestibule() {
        when(historyService.history(TemperatureSeries.VESTIBULE, EVENING, EVENING.plusHours(6)))
            .thenReturn(Mono.just(new TemperatureHistoryReply(EVENING, EVENING.plusHours(6), 60, List.of(
                new Point(EVENING, new BigDecimal("9.95"), new BigDecimal("9.90"), new BigDecimal("10.00"))))));

        webTestClient.get().uri("/vestibule/temperature/history?from=2026-12-09T18:00:00&to=2026-12-10T00:00:00")
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("""
                {"from": "2026-12-09T18:00:00", "to": "2026-12-10T00:00:00", "bucketSeconds": 60,
                 "points": [{"at": "2026-12-09T18:00:00", "avg": 9.95, "min": 9.90, "max": 10.00}]}
                """, true);
    }

    @Test
    void should_answer_400_with_the_code_for_a_refused_range_of_the_vestibule() {
        when(historyService.history(eq(TemperatureSeries.VESTIBULE), any(), any()))
            .thenReturn(Mono.error(new InvalidRangeException("from must be before to")));

        webTestClient.get().uri("/vestibule/temperature/history?from=2026-12-09T18:00:00&to=2026-12-09T18:00:00")
            .exchange()
            .expectStatus().isBadRequest()
            .expectBody()
            .jsonPath("$.errors[0].code").isEqualTo("INVALID_RANGE");
    }
}
