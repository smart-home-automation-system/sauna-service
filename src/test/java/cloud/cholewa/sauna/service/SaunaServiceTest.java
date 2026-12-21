package cloud.cholewa.sauna.service;

import cloud.cholewa.sauna.MovableClock;
import cloud.cholewa.sauna.api.model.SaunaReply;
import cloud.cholewa.sauna.door.DoorReport;
import cloud.cholewa.sauna.door.DoorSensor;
import cloud.cholewa.sauna.door.DoorState;
import cloud.cholewa.sauna.preheat.AutomationSwitch;
import cloud.cholewa.sauna.preheat.PlugReading;
import cloud.cholewa.sauna.preheat.Preheat;
import cloud.cholewa.sauna.preheat.PreheatControl;
import cloud.cholewa.sauna.preheat.PreheatPlug;
import cloud.cholewa.sauna.preheat.PreheatReason;
import cloud.cholewa.sauna.probe.CabinProbe;
import cloud.cholewa.sauna.probe.CabinReading;
import cloud.cholewa.sauna.session.SaunaSession;
import cloud.cholewa.sauna.session.SessionTracker;
import cloud.cholewa.sauna.vestibule.VestibuleReading;
import cloud.cholewa.sauna.vestibule.VestibuleThermometer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

//What GET /home/sauna answers (HAS-592): the last reading, stale after 3 min, nothing made up while there is none;
//the open session (HAS-593); the preheat plug (HAS-595); the entrance door (HAS-605); the vestibule (HAS-603)
@ExtendWith(MockitoExtension.class)
class SaunaServiceTest {

    //20:00 in Warsaw
    private static final Instant READ_AT = Instant.parse("2026-12-09T19:00:00Z");

    //the plug not read yet and no preheat open: never read as off
    private static final SaunaReply.Automation NOT_READ = new SaunaReply.Automation(null, false);
    private static final SaunaReply.Preheat NO_PLUG = new SaunaReply.Preheat(false, null, null, null, null, null, null,
        NOT_READ);

    private final MovableClock clock = new MovableClock(READ_AT);

    @Mock
    private CabinProbe cabinProbe;
    @Mock
    private SessionTracker sessionTracker;
    @Mock
    private PreheatPlug preheatPlug;
    @Mock
    private PreheatControl preheatControl;
    @Mock
    private AutomationSwitch automationSwitch;
    @Mock
    private DoorSensor doorSensor;
    @Mock
    private VestibuleThermometer vestibuleThermometer;

    @BeforeEach
    void setUp() {
        lenient().when(doorSensor.readBack()).thenReturn(Mono.empty());
    }

    //the last report of the door, read back first: its state and the time it arrived, to the second
    @Test
    void should_answer_the_door_as_it_last_reported() {
        when(doorSensor.last()).thenReturn(Optional.of(new DoorReport(DoorState.OPEN, READ_AT.plusMillis(1500))));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(null, null, true, null, NO_PLUG,
                new SaunaReply.Door("open", LocalDateTime.of(2026, 12, 9, 20, 0, 1)), null))
            .verifyComplete();
    }

    @Test
    void should_answer_the_last_reading_with_its_local_time() {
        when(cabinProbe.last()).thenReturn(Optional.of(new CabinReading(new BigDecimal("64.13"), READ_AT)));
        clock.advance(Duration.ofMinutes(2).plusSeconds(59));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(new BigDecimal("64.13"), LocalDateTime.of(2026, 12, 9, 20, 0), false, null, NO_PLUG, null, null))
            .verifyComplete();
    }

    @Test
    void should_answer_the_time_of_the_reading_to_the_second() {
        when(cabinProbe.last())
            .thenReturn(Optional.of(new CabinReading(new BigDecimal("64.13"), READ_AT.plusMillis(459).plusNanos(574))));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(new BigDecimal("64.13"), LocalDateTime.of(2026, 12, 9, 20, 0), false, null, NO_PLUG, null, null))
            .verifyComplete();
    }

    @Test
    void should_mark_a_reading_of_three_minutes_ago_stale() {
        when(cabinProbe.last()).thenReturn(Optional.of(new CabinReading(new BigDecimal("64.13"), READ_AT)));
        clock.advance(Duration.ofMinutes(3));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(new BigDecimal("64.13"), LocalDateTime.of(2026, 12, 9, 20, 0), true, null, NO_PLUG, null, null))
            .verifyComplete();
    }

    @Test
    void should_answer_no_temperature_and_stale_before_the_first_reading() {
        when(cabinProbe.last()).thenReturn(Optional.empty());

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(null, null, true, null, NO_PLUG, null, null))
            .verifyComplete();
    }

    //the reading and the time of the request, not of the call that built the Mono
    @Test
    void should_read_the_state_when_subscribed() {
        when(cabinProbe.last()).thenReturn(Optional.of(new CabinReading(new BigDecimal("64.13"), READ_AT)));
        final Mono<SaunaReply> state = state();
        clock.advance(Duration.ofMinutes(5));

        state.as(StepVerifier::create)
            .expectNext(new SaunaReply(new BigDecimal("64.13"), LocalDateTime.of(2026, 12, 9, 20, 0), true, null, NO_PLUG, null, null))
            .verifyComplete();
    }

    //HAS-593: heating until ready, with the start and the peak so far
    @Test
    void should_answer_a_heating_session() {
        when(cabinProbe.last()).thenReturn(Optional.of(new CabinReading(new BigDecimal("41.00"), READ_AT)));
        when(sessionTracker.open()).thenReturn(Optional.of(new SaunaSession(4L, READ_AT.minusSeconds(1200).plusMillis(300),
            new BigDecimal("2.31"), null, new BigDecimal("41.25"), READ_AT.minusSeconds(60), null, null)));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(new BigDecimal("41.00"), LocalDateTime.of(2026, 12, 9, 20, 0), false,
                new SaunaReply.Session("heating", LocalDateTime.of(2026, 12, 9, 19, 40), null, new BigDecimal("41.25"), null), NO_PLUG, null, null))
            .verifyComplete();
    }

    //HAS-602: the forecast of the readiness from a cabin read lately, to the second; left out from a stale one
    @Test
    void should_answer_the_forecast_of_the_readiness_only_from_a_fresh_reading() {
        final CabinReading reading = new CabinReading(new BigDecimal("41.00"), READ_AT);
        when(cabinProbe.last()).thenReturn(Optional.of(reading));
        when(sessionTracker.open()).thenReturn(Optional.of(new SaunaSession(4L, READ_AT.minusSeconds(1200),
            new BigDecimal("2.31"), null, new BigDecimal("41.00"), READ_AT, null, null)));
        when(sessionTracker.readyForecast()).thenReturn(Optional.of(READ_AT.plusSeconds(720).plusMillis(400)));
        final SaunaReply.Session forecast = new SaunaReply.Session("heating", LocalDateTime.of(2026, 12, 9, 19, 40), null,
            new BigDecimal("41.00"), LocalDateTime.of(2026, 12, 9, 20, 12));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(new BigDecimal("41.00"), LocalDateTime.of(2026, 12, 9, 20, 0), false, forecast,
                NO_PLUG, null, null))
            .verifyComplete();

        clock.advance(SaunaService.STALE_AFTER);

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(new BigDecimal("41.00"), LocalDateTime.of(2026, 12, 9, 20, 0), true,
                new SaunaReply.Session("heating", LocalDateTime.of(2026, 12, 9, 19, 40), null, new BigDecimal("41.00"),
                    null), NO_PLUG, null, null))
            .verifyComplete();
    }

    @Test
    void should_answer_a_ready_session_also_before_the_first_reading() {
        when(cabinProbe.last()).thenReturn(Optional.empty());
        when(sessionTracker.open()).thenReturn(Optional.of(new SaunaSession(4L, READ_AT.minusSeconds(1200),
            new BigDecimal("2.31"), READ_AT.minusSeconds(300), new BigDecimal("70.00"), READ_AT.minusSeconds(60), null,
            null)));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(null, null, true, new SaunaReply.Session("ready",
                LocalDateTime.of(2026, 12, 9, 19, 40), LocalDateTime.of(2026, 12, 9, 19, 55), new BigDecimal("70.00"), null), NO_PLUG, null, null))
            .verifyComplete();
    }

    //HAS-595: the plug as last read, the open preheat by hand and when it ends by itself
    @Test
    void should_answer_the_plug_and_the_open_preheat() {
        final Preheat open = new Preheat(7L, READ_AT.minusSeconds(600).plusMillis(250), PreheatReason.MANUAL, "Krzysztof");
        when(cabinProbe.last()).thenReturn(Optional.empty());
        when(preheatPlug.last()).thenReturn(Optional.of(new PlugReading(true, true, new BigDecimal("1845.2"),
            READ_AT.plusSeconds(7500), READ_AT.minusSeconds(20))));
        when(preheatControl.open()).thenReturn(Optional.of(open));
        when(preheatControl.endsAt(open)).thenReturn(Optional.of(open.startedAt().plus(Duration.ofHours(2))));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(null, null, true, null, new SaunaReply.Preheat(true, true,
                new BigDecimal("1845.2"), LocalDateTime.of(2026, 12, 9, 22, 5), LocalDateTime.of(2026, 12, 9, 19, 50),
                "manual", LocalDateTime.of(2026, 12, 9, 21, 50), NOT_READ), null, null))
            .verifyComplete();
    }

    //a plug that does not answer, or answered over 2 min ago, is not reachable - its last output is not answered
    @Test
    void should_never_read_a_plug_that_does_not_answer_as_off() {
        when(cabinProbe.last()).thenReturn(Optional.empty());
        when(preheatPlug.last()).thenReturn(Optional.of(new PlugReading(true, false, new BigDecimal("0.0"), null,
            READ_AT.minus(Duration.ofMinutes(2)))));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(null, null, true, null, NO_PLUG, null, null))
            .verifyComplete();

        when(preheatPlug.last()).thenReturn(Optional.of(new PlugReading(false, null, null, null, READ_AT)));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(null, null, true, null, NO_PLUG, null, null))
            .verifyComplete();
    }

    //HAS-596: the switch of the automation as last read, and whether the manifest lets it send
    @Test
    void should_answer_the_automation_of_the_preheat() {
        when(cabinProbe.last()).thenReturn(Optional.empty());
        when(automationSwitch.known()).thenReturn(Optional.of(false));
        when(automationSwitch.automatic()).thenReturn(true);

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(null, null, true, null, new SaunaReply.Preheat(false, null, null, null, null,
                null, null, new SaunaReply.Automation(false, true)), null, null))
            .verifyComplete();
    }

    @Test
    void should_answer_the_switch_as_stored() {
        when(automationSwitch.set(true)).thenReturn(Mono.just(true));

        sut().automation(true).as(StepVerifier::create)
            .expectNext(new SaunaReply.Automation(true, false))
            .verifyComplete();
    }

    //the last reading of the vestibule with the time its gateway heard it, to the second; fresh within 5 min
    @Test
    void should_answer_the_vestibule_as_its_gateway_last_heard_it() {
        when(vestibuleThermometer.last()).thenReturn(Optional.of(
            new VestibuleReading(new BigDecimal("9.90"), READ_AT.minusSeconds(299).plusMillis(400))));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(null, null, true, null, NO_PLUG, null,
                new SaunaReply.Vestibule(new BigDecimal("9.90"), LocalDateTime.of(2026, 12, 9, 19, 55, 1), false)))
            .verifyComplete();
    }

    //nothing heard for 5 min (five packets): the reading stays, marked stale
    @Test
    void should_answer_the_vestibule_stale_after_five_minutes() {
        when(vestibuleThermometer.last()).thenReturn(Optional.of(
            new VestibuleReading(new BigDecimal("9.90"), READ_AT.minus(Duration.ofMinutes(5)))));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(null, null, true, null, NO_PLUG, null,
                new SaunaReply.Vestibule(new BigDecimal("9.90"), LocalDateTime.of(2026, 12, 9, 19, 55), true)))
            .verifyComplete();
    }

    private Mono<SaunaReply> state() {
        return sut().state();
    }

    private SaunaService sut() {
        return new SaunaService(cabinProbe, sessionTracker, preheatPlug, preheatControl, automationSwitch, doorSensor,
            vestibuleThermometer, clock);
    }
}
