package cloud.cholewa.sauna.preheat;

import cloud.cholewa.commons.notification.NotificationPublisher;
import cloud.cholewa.sauna.MovableClock;
import cloud.cholewa.sauna.config.PreheatProperties;
import cloud.cholewa.sauna.energy.EnergyClient;
import cloud.cholewa.sauna.energy.LoadShedding;
import cloud.cholewa.sauna.error.InvalidStateException;
import cloud.cholewa.sauna.error.PreheatUnreachableException;
import cloud.cholewa.sauna.error.UnknownMemberException;
import cloud.cholewa.sauna.registry.HouseholdMembers;
import cloud.cholewa.sauna.session.SaunaSession;
import cloud.cholewa.sauna.session.SessionTracker;
import cloud.cholewa.shelly.http.ShellyRpcClient;
import cloud.cholewa.shelly.http.ShellyTimeouts;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

//The preheat (HAS-595) against a stubbed plug - a MockWebServer answering the RPC of a Plus Plug S, never the plug of the
//house - with the real client of shelly-client; the table, the household profiles and the sessions are mocked
@ExtendWith(MockitoExtension.class)
class PreheatControlTest {

    private static final ShellyTimeouts TIMEOUTS = new ShellyTimeouts(Duration.ofSeconds(1), Duration.ofSeconds(1));
    //19:00 in Warsaw
    private static final Instant START = Instant.parse("2026-12-10T18:00:00Z");
    private static final Duration TWO_HOURS = Duration.ofHours(2);
    private static final Duration SAFETY = Duration.ofMinutes(135);

    @Mock
    private PreheatRepository repository;
    @Mock
    private SessionTracker sessions;
    @Mock
    private HouseholdMembers members;
    @Mock
    private NotificationPublisher notificationPublisher;
    @Mock
    private AutomationSwitch automationSwitch;
    @Mock
    private EnergyClient energy;

    private final MovableClock clock = new MovableClock(START);

    private MockWebServer plugServer;
    private PreheatPlug plug;
    private PreheatControl sut;

    @BeforeEach
    void setUp() throws IOException {
        plugServer = new MockWebServer();
        plugServer.start();
        //the automation decides and sends nothing here - its commands are PreheatAutomationTest's
        final PreheatProperties properties = new PreheatProperties(
            plugServer.getHostName() + ":" + plugServer.getPort(), TWO_HOURS, SAFETY, Duration.ofHours(1), false);
        plug = new PreheatPlug(new ShellyRpcClient(WebClient.builder(), TIMEOUTS), properties, clock);
        sut = new PreheatControl(plug, repository, properties, sessions, members,
            new PreheatGuard(plug, notificationPublisher), new PreheatRules(properties), automationSwitch, energy, clock);
        lenient().when(sessions.isKnown()).thenReturn(true);
        lenient().when(automationSwitch.enabled()).thenReturn(Mono.just(true));
        lenient().when(energy.shedding()).thenReturn(Mono.just(new LoadShedding(false)));
        lenient().when(members.known("Krzysztof")).thenReturn(Mono.just("Krzysztof"));
        lenient().when(sessions.open()).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        plugServer.close();
    }

    //on carries the safety timer of 2 h 15 min, sent once; the preheat is stored by hand with its member
    @Test
    void should_switch_the_plug_on_with_the_safety_timer_and_store_the_preheat() throws InterruptedException {
        when(repository.open()).thenReturn(Mono.empty());
        when(repository.insert(any())).thenAnswer(call -> Mono.just(call.<Preheat>getArgument(0).withId(7L)));
        commandTaken();

        sut.command("on", "Krzysztof").as(StepVerifier::create).verifyComplete();

        final RecordedRequest command = plugServer.takeRequest();
        assertThat(command.getUrl().encodedPath()).isEqualTo("/rpc/Switch.Set");
        assertThat(command.getBody().utf8()).isEqualTo("{\"id\":0,\"on\":true,\"toggle_after\":8100}");
        assertThat(plugServer.getRequestCount()).isEqualTo(1);
        assertThat(sut.open()).contains(new Preheat(7L, START, PreheatReason.MANUAL, "Krzysztof"));
        assertThat(sut.endsAt(sut.open().orElseThrow())).contains(START.plus(TWO_HOURS));
    }

    //a second on re-arms the timer of the plug; the open preheat keeps its start
    @Test
    void should_keep_the_open_preheat_on_a_second_on() throws InterruptedException {
        final Preheat open = new Preheat(7L, START.minusSeconds(600), PreheatReason.MANUAL, "Krzysztof");
        when(repository.open()).thenReturn(Mono.just(open));
        commandTaken();

        sut.command("on", "Krzysztof").as(StepVerifier::create).verifyComplete();

        assertThat(plugServer.takeRequest().getBody().utf8()).contains("\"toggle_after\":8100");
        verify(repository, never()).insert(any());
        assertThat(sut.open()).contains(open);
    }

    @Test
    void should_switch_the_plug_off_and_end_the_preheat_by_hand() throws InterruptedException {
        final Preheat open = new Preheat(7L, START.minusSeconds(600), PreheatReason.MANUAL, "Krzysztof");
        when(repository.open()).thenReturn(Mono.just(open));
        when(repository.end(open, START, PreheatEnd.MANUAL)).thenReturn(Mono.empty());
        commandTaken();

        sut.command("off", "Krzysztof").as(StepVerifier::create).verifyComplete();

        assertThat(plugServer.takeRequest().getBody().utf8()).isEqualTo("{\"id\":0,\"on\":false}");
        verify(repository).end(open, START, PreheatEnd.MANUAL);
        assertThat(sut.open()).isEmpty();
    }

    //a refusal of the plug is a 503 and nothing is stored - the command is never repeated
    @Test
    void should_store_nothing_when_the_plug_does_not_take_the_command() {
        plugServer.enqueue(new MockResponse.Builder().code(500).body("{}").build());

        sut.command("on", "Krzysztof").as(StepVerifier::create)
            .expectError(PreheatUnreachableException.class).verify();

        assertThat(plugServer.getRequestCount()).isEqualTo(1);
        verifyNoInteractions(repository);
    }

    @Test
    void should_refuse_another_state_before_anything() {
        sut.command("toggle", "Krzysztof").as(StepVerifier::create).expectError(InvalidStateException.class).verify();

        assertThat(plugServer.getRequestCount()).isZero();
        verifyNoInteractions(members, repository);
    }

    @Test
    void should_not_call_the_plug_for_an_unknown_member() {
        when(members.known("Nobody")).thenReturn(Mono.error(new UnknownMemberException("Nobody")));

        sut.command("on", "Nobody").as(StepVerifier::create).expectError(UnknownMemberException.class).verify();

        assertThat(plugServer.getRequestCount()).isZero();
    }

    //a failed store forgets what is known: the next use reads the open preheat back from the table
    @Test
    void should_read_the_open_preheat_back_after_a_failed_store() {
        when(repository.open()).thenReturn(Mono.empty(),
            Mono.just(new Preheat(9L, START, PreheatReason.MANUAL, "Krzysztof")));
        when(repository.insert(any())).thenReturn(Mono.error(new IllegalStateException("connection lost")));
        commandTaken();

        sut.command("on", "Krzysztof").as(StepVerifier::create).expectError(IllegalStateException.class).verify();
        assertThat(sut.open()).isEmpty();

        statusAnswered(true, 1845.2);
        sut.pass().as(StepVerifier::create).verifyComplete();
        assertThat(sut.open()).contains(new Preheat(9L, START, PreheatReason.MANUAL, "Krzysztof"));
    }

    //the read of the plug kept for the API: output, draw and the running safety timer
    @Test
    void should_keep_the_read_of_the_plug() {
        when(repository.open()).thenReturn(Mono.empty());
        plugServer.enqueue(json("""
            {"id":0,"source":"HTTP_in","output":true,"apower":1845.24,"timer_started_at":1796925600.25,
             "timer_duration":8100.0}
            """));

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(plug.last()).contains(new PlugReading(true, true, new BigDecimal("1845.2"),
            Instant.parse("2026-12-10T20:15:00.250Z"), START));
    }

    //a plug that does not answer is not reachable - never off
    @Test
    void should_keep_a_plug_that_does_not_answer_as_not_reachable() {
        when(repository.open()).thenReturn(Mono.empty());
        plugServer.enqueue(new MockResponse.Builder().code(503).build());

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(plug.last()).contains(new PlugReading(false, null, null, null, START));
    }

    //HAS-595 DoD: a preheat by hand with no session ends after 2 h - the plug switched off once and the row ended
    @Test
    void should_end_a_preheat_by_hand_after_two_hours() throws InterruptedException {
        final Preheat open = new Preheat(7L, START, PreheatReason.MANUAL, "Krzysztof");
        when(repository.open()).thenReturn(Mono.just(open));

        clock.advance(TWO_HOURS.minusSeconds(1));
        statusAnswered(true, 1845.2);
        sut.pass().as(StepVerifier::create).verifyComplete();
        assertThat(plugServer.takeRequest().getUrl().encodedPath()).isEqualTo("/rpc/Switch.GetStatus");
        assertThat(plugServer.getRequestCount()).isEqualTo(1);

        clock.advance(Duration.ofSeconds(1));
        when(repository.end(open, START.plus(TWO_HOURS), PreheatEnd.TIMEOUT)).thenReturn(Mono.empty());
        statusAnswered(true, 1845.2);
        commandTaken();
        sut.pass().as(StepVerifier::create).verifyComplete();

        plugServer.takeRequest(1, TimeUnit.SECONDS);
        final RecordedRequest off = plugServer.takeRequest(1, TimeUnit.SECONDS);
        assertThat(off.getUrl().encodedPath()).isEqualTo("/rpc/Switch.Set");
        assertThat(off.getBody().utf8()).isEqualTo("{\"id\":0,\"on\":false}");
        assertThat(plugServer.getRequestCount()).isEqualTo(3);
        verify(repository).end(open, START.plus(TWO_HOURS), PreheatEnd.TIMEOUT);
        assertThat(sut.open()).isEmpty();
    }

    //the plug already off at the end (its own timer, the load shedding): no command, the preheat ends
    @Test
    void should_end_a_preheat_whose_plug_is_already_off_without_a_command() {
        final Preheat open = new Preheat(7L, START, PreheatReason.MANUAL, "Krzysztof");
        when(repository.open()).thenReturn(Mono.just(open));
        when(repository.end(open, START.plus(TWO_HOURS), PreheatEnd.TIMEOUT)).thenReturn(Mono.empty());
        clock.advance(TWO_HOURS);
        statusAnswered(false, 3.4);

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(plugServer.getRequestCount()).isEqualTo(1);
        assertThat(sut.open()).isEmpty();
    }

    //an off sent to a plug that does not answer waits for its return; the preheat stays open
    @Test
    void should_wait_for_a_plug_that_does_not_answer_at_the_end() {
        final Preheat open = new Preheat(7L, START, PreheatReason.MANUAL, "Krzysztof");
        when(repository.open()).thenReturn(Mono.just(open));
        clock.advance(TWO_HOURS);
        plugServer.enqueue(new MockResponse.Builder().code(503).build());

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(plugServer.getRequestCount()).isEqualTo(1);
        verify(repository, never()).end(any(), any(), any());
        assertThat(sut.open()).contains(open);
    }

    //a failed off keeps the preheat open for the next pass, and never fails the pass
    @Test
    void should_keep_the_preheat_open_when_the_off_fails() {
        final Preheat open = new Preheat(7L, START, PreheatReason.MANUAL, "Krzysztof");
        when(repository.open()).thenReturn(Mono.just(open));
        clock.advance(TWO_HOURS);
        statusAnswered(true, 1845.2);
        plugServer.enqueue(new MockResponse.Builder().code(500).body("{}").build());

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(plugServer.getRequestCount()).isEqualTo(2);
        verify(repository, never()).end(any(), any(), any());
        assertThat(sut.open()).contains(open);
    }

    //with a session open a preheat by hand ends with it (HAS-596), not after 2 h
    @Test
    void should_not_end_a_preheat_by_hand_while_a_session_is_open() {
        final Preheat open = new Preheat(7L, START, PreheatReason.MANUAL, "Krzysztof");
        when(repository.open()).thenReturn(Mono.just(open));
        when(sessions.open()).thenReturn(Optional.of(new SaunaSession(4L, START, new BigDecimal("12.00"), null,
            new BigDecimal("40.00"), START.plusSeconds(3600), null, null)));
        clock.advance(TWO_HOURS.plusMinutes(10));
        statusAnswered(true, 1845.2);

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(plugServer.getRequestCount()).isEqualTo(1);
        assertThat(sut.endsAt(open)).isEmpty();
        verify(repository, never()).end(any(), any(), any());
    }

    //a preheat of a session ends with it (HAS-596), never after the 2 h of a preheat by hand
    @Test
    void should_never_time_out_a_preheat_of_a_session() {
        final Preheat open = new Preheat(7L, START, PreheatReason.SESSION, null);
        when(repository.open()).thenReturn(Mono.just(open));
        //its session still open: with none, the automation ends a preheat of a session (HAS-596)
        when(sessions.open()).thenReturn(Optional.of(new SaunaSession(4L, START, new BigDecimal("12.00"), null,
            new BigDecimal("40.00"), START.plusSeconds(3600), null, null)));
        clock.advance(TWO_HOURS.plusMinutes(10));
        statusAnswered(true, 1845.2);

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(sut.endsAt(open)).isEmpty();
        verify(repository, never()).end(any(), any(), any());
    }

    //after a restart the open preheat is read back with its reason and start, and its 2 h still count from that start
    @Test
    void should_read_the_open_preheat_back_after_a_restart() {
        final Preheat open = new Preheat(7L, START.minus(Duration.ofMinutes(100)), PreheatReason.MANUAL, "Krzysztof");
        when(repository.open()).thenReturn(Mono.just(open));
        statusAnswered(true, 1845.2);

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(sut.open()).contains(open);
        assertThat(sut.endsAt(open)).contains(START.plus(Duration.ofMinutes(20)));
    }

    //HAS-595 guard: a heater someone else switched on without a timer, no preheat open - one off, the channel told
    @Test
    void should_switch_off_a_heater_with_no_timer_and_no_preheat() throws InterruptedException {
        when(repository.open()).thenReturn(Mono.empty());
        when(notificationPublisher.publishAlert(any())).thenReturn(Mono.empty());
        statusAnswered(true, 1845.2);
        commandTaken();

        sut.pass().as(StepVerifier::create).verifyComplete();

        plugServer.takeRequest();
        assertThat(plugServer.takeRequest().getBody().utf8()).isEqualTo("{\"id\":0,\"on\":false}");
        verify(notificationPublisher).publishAlert(
            "The preheat plug of the sauna drew 1845.2 W with no timer and no preheat of the service - switched off");
    }

    //the end of a preheat in time and the guard never both send an off in one pass
    @Test
    void should_send_one_off_when_a_preheat_ends_in_time() {
        final Preheat open = new Preheat(7L, START, PreheatReason.MANUAL, "Krzysztof");
        when(repository.open()).thenReturn(Mono.just(open));
        when(repository.end(open, START.plus(TWO_HOURS), PreheatEnd.TIMEOUT)).thenReturn(Mono.empty());
        clock.advance(TWO_HOURS);
        statusAnswered(true, 1845.2);
        commandTaken();

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(plugServer.getRequestCount()).isEqualTo(2);
        verifyNoInteractions(notificationPublisher);
    }

    private void commandTaken() {
        plugServer.enqueue(json("{\"was_on\":false}"));
    }

    private void statusAnswered(final boolean on, final double power) {
        plugServer.enqueue(json("{\"id\":0,\"source\":\"HTTP_in\",\"output\":%s,\"apower\":%s}".formatted(on, power)));
    }

    private static MockResponse json(final String body) {
        return new MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build();
    }
}
