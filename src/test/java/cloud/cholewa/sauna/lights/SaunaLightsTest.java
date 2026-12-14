package cloud.cholewa.sauna.lights;

import cloud.cholewa.sauna.MovableClock;
import cloud.cholewa.sauna.config.LightsProperties;
import cloud.cholewa.sauna.lights.LightCommand.Reason;
import cloud.cholewa.sauna.probe.CabinReading;
import cloud.cholewa.sauna.session.KnownSessions;
import cloud.cholewa.sauna.session.SaunaSession;
import cloud.cholewa.sauna.session.SessionTracker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

//HAS-606: the pass and the door of the lights against a mocked light-service - a colour counts as taken only once
//light-service took it, and nothing leaves the service while sauna.lights.automatic is false
@ExtendWith(MockitoExtension.class)
class SaunaLightsTest {

    private static final long CABIN = 127;
    private static final long VESTIBULE = 128;
    private static final Instant START = Instant.parse("2026-12-14T17:00:00Z");
    private static final SaunaSession SESSION = new SaunaSession(1L, START, new BigDecimal("4.0"), null,
        new BigDecimal("4.0"), START, null, null);
    private static final KnownSessions OPEN = new KnownSessions(true, SESSION);
    private static final KnownSessions IDLE = new KnownSessions(true, null);

    @Mock
    private LightClient client;
    @Mock
    private SessionTracker sessions;

    private final MovableClock clock = new MovableClock(START);

    @BeforeEach
    void setUp() {
        lenient().when(sessions.sessions()).thenReturn(IDLE);
        lenient().when(client.read(any(Long.class))).thenReturn(Mono.just(LightReading.unknown()));
    }

    @Test
    void should_light_both_lights_white_at_the_start_of_a_session() {
        when(sessions.sessions()).thenReturn(OPEN);
        when(client.send(any())).thenReturn(Mono.empty());
        final SaunaLights sut = sut(true);

        sut.pass().as(StepVerifier::create).verifyComplete();

        verify(client).send(new LightCommand(CABIN, LightColor.of(255, 255, 255, 100), LightRules.WHITE,
            Reason.SESSION));
        verify(client).send(new LightCommand(VESTIBULE, LightColor.of(255, 255, 255, 100), LightRules.WHITE,
            Reason.SESSION));
        assertThat(sut.known().sent()).containsOnlyKeys(CABIN, VESTIBULE);
    }

    //a colour light-service refused is sent again with the next pass; the one it took is not
    @Test
    void should_send_a_refused_colour_again_with_the_next_pass() {
        when(sessions.sessions()).thenReturn(OPEN);
        when(client.send(any())).thenReturn(Mono.error(new IllegalStateException("light-service answered 502")),
            Mono.empty(), Mono.empty());
        final SaunaLights sut = sut(true);

        sut.pass().as(StepVerifier::create).verifyComplete();
        clock.advance(Duration.ofSeconds(30));
        sut.pass().as(StepVerifier::create).verifyComplete();

        verify(client, times(2)).send(new LightCommand(CABIN, LightColor.of(255, 255, 255, 100), LightRules.WHITE,
            Reason.SESSION));
        verify(client, times(1)).send(new LightCommand(VESTIBULE, LightColor.of(255, 255, 255, 100),
            LightRules.WHITE, Reason.SESSION));
    }

    @Test
    void should_switch_both_off_once_at_the_end_of_the_session() {
        when(sessions.sessions()).thenReturn(OPEN, IDLE, IDLE);
        when(client.send(any())).thenReturn(Mono.empty());
        final SaunaLights sut = sut(true);

        sut.pass().as(StepVerifier::create).verifyComplete();
        sut.pass().as(StepVerifier::create).verifyComplete();
        sut.pass().as(StepVerifier::create).verifyComplete();

        verify(client).send(LightCommand.off(CABIN));
        verify(client).send(LightCommand.off(VESTIBULE));
    }

    @Test
    void should_send_nothing_while_not_automatic() {
        when(sessions.sessions()).thenReturn(OPEN);
        final SaunaLights sut = sut(false);

        sut.pass().as(StepVerifier::create).verifyComplete();

        verify(client, never()).send(any());
        assertThat(sut.known().sent()).containsOnlyKeys(CABIN, VESTIBULE);
    }

    @Test
    void should_read_no_light_while_idle() {
        when(sessions.sessions()).thenReturn(IDLE);

        sut(true).pass().as(StepVerifier::create).verifyComplete();

        verify(client, never()).read(any(Long.class));
        verify(client, never()).send(any());
    }

    @Test
    void should_light_the_door() {
        when(client.read(CABIN)).thenReturn(Mono.just(new LightReading(false, "external", START)));
        when(client.read(VESTIBULE)).thenReturn(Mono.just(new LightReading(true, "sauna", START)));
        when(client.send(any())).thenReturn(Mono.empty());

        sut(true).door().as(StepVerifier::create).verifyComplete();

        verify(client).send(new LightCommand(CABIN, LightColor.of(255, 255, 255, 100), LightRules.WHITE, Reason.DOOR));
        verify(client, times(1)).send(any());
    }

    //the call of the sensor never waits for light-service
    @Test
    void should_answer_the_door_at_once() {
        when(client.read(any(Long.class))).thenReturn(Mono.never());

        sut(true).doorOpened().as(StepVerifier::create).verifyComplete();
    }

    //a reading of the probe gets a pass at once: the new hue leaves for light-service within the reading, and the pass of
    //the probe does not wait for it
    @Test
    void should_follow_a_reading_at_once() {
        when(sessions.sessions()).thenReturn(OPEN);
        when(client.send(any())).thenReturn(Mono.empty());
        final SaunaLights sut = sut(true);
        sut.pass().as(StepVerifier::create).verifyComplete();
        clock.advance(Duration.ofSeconds(5));

        sut.observe(new CabinReading(new BigDecimal("60.2"), clock.instant())).as(StepVerifier::create).verifyComplete();

        verify(client).send(new LightCommand(CABIN, LightColor.of(0, 255, 0, 1), 20, Reason.BAND));
        verify(client).send(new LightCommand(VESTIBULE, LightColor.of(0, 255, 0, 100), 20, Reason.BAND));
        assertThat(sut.known().band()).isEqualTo(20);
    }

    @Test
    void should_not_make_the_probe_wait_for_light_service() {
        when(sessions.sessions()).thenReturn(OPEN);
        when(client.read(any(Long.class))).thenReturn(Mono.never());

        sut(true).observe(new CabinReading(new BigDecimal("60.2"), START.plusSeconds(5)))
            .as(StepVerifier::create)
            .verifyComplete();
    }

    //light-service slow: while a pass for a reading waits in the lane, the readings after it ride with it - one pass
    //waits at most, and it takes the newest reading
    @Test
    void should_let_the_readings_ride_with_the_pass_that_waits() {
        final Sinks.One<LightReading> slow = Sinks.one();
        when(sessions.sessions()).thenReturn(OPEN);
        when(client.read(any(Long.class))).thenReturn(slow.asMono());
        when(client.send(any())).thenReturn(Mono.empty());
        final SaunaLights sut = sut(true);

        sut.observe(new CabinReading(new BigDecimal("41.0"), START.plusSeconds(5))).as(StepVerifier::create)
            .verifyComplete();
        sut.observe(new CabinReading(new BigDecimal("45.0"), START.plusSeconds(10))).as(StepVerifier::create)
            .verifyComplete();
        sut.observe(new CabinReading(new BigDecimal("50.0"), START.plusSeconds(15))).as(StepVerifier::create)
            .verifyComplete();
        verify(sessions, times(1)).sessions();

        slow.tryEmitValue(LightReading.unknown());

        verify(sessions, times(2)).sessions();
        assertThat(sut.known().band()).isEqualTo(10);
        verify(client).send(new LightCommand(CABIN, LightColor.of(0, 255, 255, 1), 10, Reason.SESSION));
    }

    //a pass every 5 s with nothing to send reads the lights only every 30 s; a pass that sends reads them first
    @Test
    void should_read_the_lights_when_a_command_is_due_or_every_30_s() {
        when(sessions.sessions()).thenReturn(OPEN);
        when(client.send(any())).thenReturn(Mono.empty());
        final SaunaLights sut = sut(true);
        sut.pass().as(StepVerifier::create).verifyComplete();
        verify(client, times(1)).read(CABIN);

        for (int pass = 0; pass < 5; pass++) {
            clock.advance(Duration.ofSeconds(5));
            sut.pass().as(StepVerifier::create).verifyComplete();
        }
        verify(client, times(1)).read(CABIN);

        clock.advance(Duration.ofSeconds(5));
        sut.pass().as(StepVerifier::create).verifyComplete();
        verify(client, times(2)).read(CABIN);

        clock.advance(Duration.ofSeconds(5));
        sut.counted(new CabinReading(new BigDecimal("45.0"), clock.instant()));
        sut.pass().as(StepVerifier::create).verifyComplete();
        verify(client, times(3)).read(CABIN);
    }

    private SaunaLights sut(final boolean automatic) {
        final LightsProperties properties = new LightsProperties(CABIN, VESTIBULE, 1, 100, new BigDecimal("40"),
            new BigDecimal("80"), new BigDecimal("1"), new BigDecimal("0.5"), Duration.ofMinutes(20), automatic);
        final SaunaLights sut = new SaunaLights(new LightRules(properties), client, sessions, properties, clock);
        sut.counted(new CabinReading(new BigDecimal("12.0"), START));
        return sut;
    }
}
