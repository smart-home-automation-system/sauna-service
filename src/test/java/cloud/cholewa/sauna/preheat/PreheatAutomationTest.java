package cloud.cholewa.sauna.preheat;

import cloud.cholewa.commons.notification.NotificationPublisher;
import cloud.cholewa.sauna.MovableClock;
import cloud.cholewa.sauna.config.PreheatProperties;
import cloud.cholewa.sauna.energy.EnergyClient;
import cloud.cholewa.sauna.energy.LoadShedding;
import cloud.cholewa.sauna.registry.HouseholdMembers;
import cloud.cholewa.sauna.session.SaunaSession;
import cloud.cholewa.sauna.session.SessionTracker;
import cloud.cholewa.shelly.http.ShellyRpcClient;
import cloud.cholewa.shelly.http.ShellyTimeouts;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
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
import static org.mockito.Mockito.when;

//The automation of the preheat (HAS-596) in the pass of the plug, against a stubbed plug - a MockWebServer answering the
//RPC of a Plus Plug S, never the plug of the house; the table, the sessions, the switch and energy-service are mocked
@ExtendWith(MockitoExtension.class)
class PreheatAutomationTest {

    private static final ShellyTimeouts TIMEOUTS = new ShellyTimeouts(Duration.ofSeconds(1), Duration.ofSeconds(1));
    //19:00 in Warsaw - the pod starts, the session a minute later
    private static final Instant POD_START = Instant.parse("2026-12-10T18:00:00Z");
    private static final Instant SESSION_START = POD_START.plusSeconds(60);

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

    private final MovableClock clock = new MovableClock(POD_START);

    private MockWebServer plugServer;

    @BeforeEach
    void setUp() throws IOException {
        plugServer = new MockWebServer();
        plugServer.start();
        lenient().when(sessions.isKnown()).thenReturn(true);
        lenient().when(automationSwitch.enabled()).thenReturn(Mono.just(true));
    }

    @AfterEach
    void tearDown() {
        plugServer.close();
    }

    //on with the safety timer at the start of a session, and a preheat of the session stored
    @Test
    void should_switch_on_and_open_a_preheat_of_the_session_at_the_start() throws InterruptedException {
        final PreheatControl sut = control(true);
        when(sessions.open()).thenReturn(Optional.of(session()));
        when(repository.open()).thenReturn(Mono.empty());
        when(repository.insert(any())).thenAnswer(call -> Mono.just(call.<Preheat>getArgument(0).withId(9L)));
        when(energy.shedding()).thenReturn(Mono.just(new LoadShedding(false)));
        statusAnswered(false, 3.4);
        commandTaken();

        sut.pass().as(StepVerifier::create).verifyComplete();

        plugServer.takeRequest(1, TimeUnit.SECONDS);
        assertThat(plugServer.takeRequest(1, TimeUnit.SECONDS).getBody().utf8()).isEqualTo("{\"id\":0,\"on\":true,\"toggle_after\":8100}");
        assertThat(sut.open()).contains(new Preheat(9L, clock.instant(), PreheatReason.SESSION, null));
    }

    //DoD: the load shedding case - no on while energy-service sheds the loads
    @Test
    void should_not_switch_on_during_the_load_shedding() {
        final PreheatControl sut = control(true);
        when(sessions.open()).thenReturn(Optional.of(session()));
        when(repository.open()).thenReturn(Mono.empty());
        when(energy.shedding()).thenReturn(Mono.just(new LoadShedding(true)));
        statusAnswered(false, 0.0);

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(plugServer.getRequestCount()).isEqualTo(1);
        verify(repository, never()).insert(any());
    }

    //energy-service not answering: the load shedding not known, no on (the button still works)
    @Test
    void should_not_switch_on_while_the_load_shedding_is_not_known() {
        final PreheatControl sut = control(true);
        when(sessions.open()).thenReturn(Optional.of(session()));
        when(repository.open()).thenReturn(Mono.empty());
        when(energy.shedding()).thenReturn(Mono.just(LoadShedding.unknown()));
        statusAnswered(false, 0.0);

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(plugServer.getRequestCount()).isEqualTo(1);
    }

    //off at the end of the session, the preheat ended with it
    @Test
    void should_switch_off_and_end_the_preheat_at_the_end_of_the_session() throws InterruptedException {
        final PreheatControl sut = control(true);
        final Preheat open = new Preheat(9L, SESSION_START, PreheatReason.SESSION, null);
        when(repository.open()).thenReturn(Mono.just(open));
        when(sessions.open()).thenReturn(Optional.of(session()));
        statusAnswered(true, 1845.2, SESSION_START.plusSeconds(8100));
        sut.pass().as(StepVerifier::create).verifyComplete();

        when(sessions.open()).thenReturn(Optional.empty());
        when(repository.end(open, clock.instant(), PreheatEnd.SESSION)).thenReturn(Mono.empty());
        statusAnswered(true, 1845.2, SESSION_START.plusSeconds(8100));
        commandTaken();
        sut.pass().as(StepVerifier::create).verifyComplete();

        plugServer.takeRequest(1, TimeUnit.SECONDS);
        plugServer.takeRequest(1, TimeUnit.SECONDS);
        assertThat(plugServer.takeRequest(1, TimeUnit.SECONDS).getBody().utf8()).isEqualTo("{\"id\":0,\"on\":false}");
        verify(repository).end(open, clock.instant(), PreheatEnd.SESSION);
        assertThat(sut.open()).isEmpty();
    }

    //DoD: with sauna.preheat.automatic false the rules decide and log, and no command leaves the service - neither the on
    //of a start nor the off of an end; nothing is stored
    @Test
    void should_send_nothing_while_automatic_is_false() {
        final PreheatControl sut = control(false);
        when(repository.open()).thenReturn(Mono.empty());
        lenient().when(energy.shedding()).thenReturn(Mono.just(new LoadShedding(false)));
        when(sessions.open()).thenReturn(Optional.of(session()));
        statusAnswered(false, 3.4);
        sut.pass().as(StepVerifier::create).verifyComplete();

        when(sessions.open()).thenReturn(Optional.empty());
        statusAnswered(true, 3.4);
        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(plugServer.getRequestCount()).isEqualTo(2);
        verify(repository, never()).insert(any());
        verify(repository, never()).end(any(), any(), any());
    }

    //with automatic false a preheat of a session an earlier pod opened still ends with its session in the table - no
    //command - or it would stay open and keep the guard off
    @Test
    void should_end_a_preheat_of_a_session_in_the_table_while_automatic_is_false() {
        final PreheatControl sut = control(false);
        final Preheat open = new Preheat(9L, SESSION_START, PreheatReason.SESSION, null);
        when(repository.open()).thenReturn(Mono.just(open));
        when(sessions.open()).thenReturn(Optional.empty());
        when(repository.end(open, clock.instant(), PreheatEnd.SESSION)).thenReturn(Mono.empty());
        statusAnswered(true, 3.4, SESSION_START.plusSeconds(8100));

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(plugServer.getRequestCount()).isEqualTo(1);
        verify(repository).end(open, clock.instant(), PreheatEnd.SESSION);
        assertThat(sut.open()).isEmpty();
    }

    //a command by hand overrides an on of the automation still waiting for its confirmation
    @Test
    void should_not_send_an_on_again_over_an_off_by_hand() throws InterruptedException {
        final PreheatControl sut = control(true);
        when(sessions.open()).thenReturn(Optional.of(session()));
        when(repository.open()).thenReturn(Mono.empty());
        when(repository.insert(any())).thenAnswer(call -> Mono.just(call.<Preheat>getArgument(0).withId(9L)));
        when(energy.shedding()).thenReturn(Mono.just(new LoadShedding(false)));
        when(members.known("Krzysztof")).thenReturn(Mono.just("Krzysztof"));
        when(repository.end(any(), any(), any())).thenReturn(Mono.empty());
        statusAnswered(false, 3.4);
        commandTaken();
        sut.pass().as(StepVerifier::create).verifyComplete();

        commandTaken();
        sut.command("off", "Krzysztof").as(StepVerifier::create).verifyComplete();

        clock.advance(Duration.ofMinutes(2));
        statusAnswered(false, 3.4);
        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(plugServer.getRequestCount()).isEqualTo(4);
    }

    private PreheatControl control(final boolean automatic) {
        final PreheatProperties properties = new PreheatProperties(plugServer.getHostName() + ":" + plugServer.getPort(),
            Duration.ofHours(2), Duration.ofMinutes(135), Duration.ofHours(1), automatic);
        final PreheatPlug plug = new PreheatPlug(new ShellyRpcClient(WebClient.builder(), TIMEOUTS), properties, clock);
        final PreheatControl control = new PreheatControl(plug, repository, properties, sessions, members,
            new PreheatGuard(plug, notificationPublisher), new PreheatRules(properties), automationSwitch, energy, clock);
        //the pod started before the session: its start is one to switch on
        clock.advance(Duration.ofSeconds(90));
        return control;
    }

    private static SaunaSession session() {
        return new SaunaSession(4L, SESSION_START, new BigDecimal("2.31"), null, new BigDecimal("6.00"),
            SESSION_START.plusSeconds(30), null, null);
    }

    private void commandTaken() {
        plugServer.enqueue(json("{\"was_on\":false}"));
    }

    private void statusAnswered(final boolean on, final double power) {
        plugServer.enqueue(json("{\"id\":0,\"source\":\"HTTP_in\",\"output\":%s,\"apower\":%s}".formatted(on, power)));
    }

    private void statusAnswered(final boolean on, final double power, final Instant safetyOffAt) {
        plugServer.enqueue(json(("{\"id\":0,\"source\":\"HTTP_in\",\"output\":%s,\"apower\":%s,"
            + "\"timer_started_at\":%s,\"timer_duration\":8100.0}")
            .formatted(on, power, safetyOffAt.getEpochSecond() - 8100)));
    }

    private static MockResponse json(final String body) {
        return new MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build();
    }
}
