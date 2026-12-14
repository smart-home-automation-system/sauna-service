package cloud.cholewa.sauna.door;

import cloud.cholewa.sauna.MovableClock;
import cloud.cholewa.sauna.lights.SaunaLights;
import cloud.cholewa.sauna.session.SessionTracker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

//The reports of the entrance door (HAS-605): stored, kept and given to the sessions - also when the store failed - and
//the last stored report read back once after a start
@ExtendWith(MockitoExtension.class)
class DoorSensorTest {

    private static final Instant EVENING = Instant.parse("2026-12-07T20:18:08Z");

    @Mock
    private DoorReportRepository repository;
    @Mock
    private SessionTracker sessionTracker;
    @Mock
    private SaunaLights lights;

    private final MovableClock clock = new MovableClock(EVENING);

    private DoorSensor sut() {
        return new DoorSensor(repository, sessionTracker, lights, clock);
    }

    @Test
    void should_store_keep_and_tell_the_sessions_of_a_report() {
        final DoorReport report = new DoorReport(DoorState.OPEN, EVENING);
        when(repository.save(report)).thenReturn(Mono.empty());
        when(sessionTracker.heard(EVENING)).thenReturn(Mono.empty());
        when(lights.doorOpened()).thenReturn(Mono.empty());
        final DoorSensor sut = sut();

        sut.report(DoorState.OPEN).as(StepVerifier::create).verifyComplete();

        assertThat(sut.last()).contains(report);
        verify(sessionTracker).heard(EVENING);
        verify(lights).doorOpened();
    }

    //the report is the fact: a lost row only forgets it at a restart
    @Test
    void should_count_a_report_whose_store_failed() {
        when(repository.save(any())).thenReturn(Mono.error(new IllegalStateException("connection lost")));
        when(sessionTracker.heard(EVENING)).thenReturn(Mono.empty());
        final DoorSensor sut = sut();

        sut.report(DoorState.CLOSED).as(StepVerifier::create).verifyComplete();

        assertThat(sut.last()).contains(new DoorReport(DoorState.CLOSED, EVENING));
        verify(sessionTracker).heard(EVENING);
        verify(lights, never()).doorOpened();
    }

    @Test
    void should_read_the_last_report_back_once() {
        final DoorReport stored = new DoorReport(DoorState.CLOSED, EVENING.minusSeconds(600));
        when(repository.last()).thenReturn(Mono.just(stored));
        final DoorSensor sut = sut();

        sut.readBack().as(StepVerifier::create).verifyComplete();
        sut.readBack().as(StepVerifier::create).verifyComplete();

        assertThat(sut.last()).contains(stored);
        verify(repository, times(1)).last();
    }

    @Test
    void should_know_no_door_before_its_first_report() {
        when(repository.last()).thenReturn(Mono.empty());
        final DoorSensor sut = sut();

        sut.readBack().as(StepVerifier::create).verifyComplete();

        assertThat(sut.last()).isEmpty();
    }

    @Test
    void should_read_back_again_after_a_failed_read() {
        when(repository.last())
            .thenReturn(Mono.error(new IllegalStateException("connection lost")))
            .thenReturn(Mono.just(new DoorReport(DoorState.OPEN, EVENING.minusSeconds(60))));
        final DoorSensor sut = sut();

        sut.readBack().as(StepVerifier::create).verifyComplete();
        assertThat(sut.last()).isEmpty();

        sut.readBack().as(StepVerifier::create).verifyComplete();
        assertThat(sut.last()).contains(new DoorReport(DoorState.OPEN, EVENING.minusSeconds(60)));
    }

    //a read back slower than a report must not replace the newer report
    @Test
    void should_keep_a_report_newer_than_the_one_read_back() {
        when(repository.save(any())).thenReturn(Mono.empty());
        when(sessionTracker.heard(EVENING)).thenReturn(Mono.empty());
        when(repository.last()).thenReturn(Mono.just(new DoorReport(DoorState.CLOSED, EVENING.minus(Duration.ofHours(2)))));
        when(lights.doorOpened()).thenReturn(Mono.empty());
        final DoorSensor sut = sut();

        sut.report(DoorState.OPEN).as(StepVerifier::create).verifyComplete();
        sut.readBack().as(StepVerifier::create).verifyComplete();

        assertThat(sut.last()).contains(new DoorReport(DoorState.OPEN, EVENING));
    }
}
