package cloud.cholewa.sauna.session;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cloud.cholewa.home.model.HouseholdEvent;
import cloud.cholewa.home.model.HouseholdNotification;
import cloud.cholewa.home.model.RoomName;
import cloud.cholewa.sauna.MovableClock;
import cloud.cholewa.sauna.config.SessionProperties;
import cloud.cholewa.sauna.door.DoorReport;
import cloud.cholewa.sauna.door.DoorReportRepository;
import cloud.cholewa.sauna.door.DoorState;
import cloud.cholewa.sauna.error.NoSessionException;
import cloud.cholewa.sauna.household.HouseholdNotifier;
import cloud.cholewa.sauna.probe.CabinReading;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

//The sessions as they happen (HAS-593): read back once from the database, a change kept only once it is stored, what is
//known forgotten after a failed store and read back, the end by hand, and what the household is told (HAS-594); the
//rules themselves are SessionRulesTest
@ExtendWith(MockitoExtension.class)
class SessionTrackerTest {

    private static final Instant EVENING = Instant.parse("2026-12-10T17:00:00Z");
    private static final SessionProperties PROPERTIES = new SessionProperties(new BigDecimal("3"), Duration.ofMinutes(10),
        new BigDecimal("65"), new BigDecimal("62"), Duration.ofMinutes(10), Duration.ofMinutes(90),
        Duration.ofMinutes(20), new BigDecimal("50"), Duration.ofMinutes(45));

    @Mock
    private SessionRepository repository;

    @Mock
    private HouseholdNotifier notifier;

    @Mock
    private DoorReportRepository doorRepository;

    private final MovableClock clock = new MovableClock(EVENING);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    private SessionTracker sut;

    @BeforeEach
    void setUp() {
        sut = new SessionTracker(new SessionRules(PROPERTIES), new ReadyForecast(PROPERTIES), repository, doorRepository, PROPERTIES, notifier, clock);
        //the broker does not confirm unless a test says so: nothing is marked told
        lenient().when(notifier.tell(any())).thenReturn(Mono.just(false));
        //the door never reported unless a test says so
        lenient().when(doorRepository.last()).thenReturn(Mono.empty());
        logs.start();
        ((Logger) LoggerFactory.getLogger(SessionTracker.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(SessionTracker.class)).detachAppender(logs);
    }

    @Test
    void should_know_no_session_before_the_database_was_read() {
        assertThat(sut.open()).isEmpty();
    }

    //the open session of before the restart, read back once: the next reading neither loses nor doubles it
    @Test
    void should_read_the_open_session_back_once_and_continue_it() {
        final SaunaSession open = new SaunaSession(5L, EVENING.minusSeconds(600), new BigDecimal("2.31"), null,
            new BigDecimal("40.00"), EVENING.minusSeconds(60), null, null);
        when(repository.open()).thenReturn(Mono.just(open));
        when(repository.readingsSince(EVENING.minus(Duration.ofMinutes(10)))).thenReturn(Flux.empty());
        when(repository.save(any())).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        sut.observe(reading(0, "39.00")).as(StepVerifier::create).verifyComplete();
        sut.observe(reading(1, "41.00")).as(StepVerifier::create).verifyComplete();

        assertThat(sut.open()).contains(open.withPeak(reading(1, "41.00")));
        verify(repository, times(1)).open();
        verify(repository, never()).rearmable(any());
        verify(repository, times(1)).save(open.withPeak(reading(1, "41.00")));
    }

    //HAS-602: nothing before the database was read; then the line of the readings it followed, 2 C a minute to 65 C
    @Test
    void should_forecast_the_readiness_from_the_readings_it_followed() {
        idleDatabase();
        when(repository.save(any())).thenAnswer(invocation -> Mono.just(invocation.<SaunaSession>getArgument(0).withId(9L)));

        assertThat(sut.readyForecast()).isEmpty();

        for (int minute = 0; minute <= 10; minute++) {
            sut.observe(reading(minute, String.valueOf(25 + 2 * minute))).as(StepVerifier::create).verifyComplete();
        }

        assertThat(sut.readyForecast()).contains(EVENING.plus(Duration.ofMinutes(10)).plus(Duration.ofSeconds(600)));
    }

    @Test
    void should_store_a_started_session_and_keep_it_with_its_id() {
        idleDatabase();
        when(repository.save(any())).thenAnswer(invocation -> Mono.just(invocation.<SaunaSession>getArgument(0).withId(9L)));

        sut.observe(reading(0, "20.00")).as(StepVerifier::create).verifyComplete();
        sut.observe(reading(1, "23.00")).as(StepVerifier::create).verifyComplete();

        assertThat(sut.open()).contains(SaunaSession.started(reading(1, "23.00")).withId(9L));
        assertThat(infos()).containsExactly("The sessions of the sauna read back: none open",
            "The session of the sauna started at 2026-12-10T17:01:00Z stored: ready at null, peak 23.00 C, ended at null "
                + "by null");
    }

    //the insert may have been carried out all the same: forgotten, read back with the next reading - which finds the row
    @Test
    void should_forget_what_it_knows_after_a_failed_store_and_read_it_back() {
        idleDatabase();
        final SaunaSession started = SaunaSession.started(reading(1, "23.00"));
        when(repository.save(any())).thenReturn(Mono.error(new IllegalStateException("connection lost")));

        sut.observe(reading(0, "20.00")).as(StepVerifier::create).verifyComplete();
        sut.observe(reading(1, "23.00")).as(StepVerifier::create).verifyComplete();

        assertThat(sut.open()).isEmpty();
        assertThat(warnings()).containsExactly("A change of the session of the sauna was not stored, read back and "
            + "decided again with the next reading: java.lang.IllegalStateException: connection lost");

        when(repository.open()).thenReturn(Mono.just(started.withId(3L)));
        sut.observe(reading(2, "24.00")).as(StepVerifier::create).verifyComplete();

        verify(repository, times(2)).open();
    }

    //a database that cannot be read fails no pass of the probe
    @Test
    void should_swallow_a_database_that_cannot_be_read() {
        when(repository.open()).thenReturn(Mono.error(new IllegalStateException("no connection")));

        sut.observe(reading(0, "20.00")).as(StepVerifier::create).verifyComplete();

        assertThat(sut.open()).isEmpty();
        assertThat(warnings()).containsExactly("The sessions of the sauna were not followed for this reading, read back "
            + "with the next one: java.lang.IllegalStateException: no connection");
    }

    @Test
    void should_end_the_open_session_by_hand_now() {
        final SaunaSession open = new SaunaSession(5L, EVENING.minusSeconds(3600), new BigDecimal("2.31"),
            EVENING.minusSeconds(1800), new BigDecimal("90.00"), EVENING.minusSeconds(600), null, null);
        when(repository.open()).thenReturn(Mono.just(open));
        when(repository.readingsSince(any())).thenReturn(Flux.empty());
        when(repository.save(any())).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        clock.advance(Duration.ofMinutes(1));

        final SaunaSession ended = open.endedAt(EVENING.plusSeconds(60), EndedBy.DASHBOARD);
        sut.end(EndedBy.DASHBOARD).as(StepVerifier::create).expectNext(ended).verifyComplete();

        assertThat(sut.open()).isEmpty();
    }

    //the request was given up while the end was stored: it may be in the database, so it is read back, never guessed
    @Test
    void should_forget_what_it_knows_when_an_end_is_cancelled_while_stored() {
        final SaunaSession open = new SaunaSession(5L, EVENING.minusSeconds(3600), new BigDecimal("2.31"),
            EVENING.minusSeconds(1800), new BigDecimal("90.00"), EVENING.minusSeconds(600), null, null);
        when(repository.open()).thenReturn(Mono.just(open));
        when(repository.readingsSince(any())).thenReturn(Flux.empty());
        when(repository.save(any())).thenReturn(Mono.never());
        sut.observe(reading(0, "80.00")).as(StepVerifier::create).verifyComplete();
        assertThat(sut.open()).contains(open);

        sut.end(EndedBy.DASHBOARD).subscribe().dispose();

        assertThat(sut.open()).isEmpty();
    }

    @Test
    void should_refuse_an_end_without_an_open_session() {
        idleDatabase();

        sut.end(EndedBy.DASHBOARD).as(StepVerifier::create).verifyError(NoSessionException.class);

        verify(repository, never()).save(any());
    }

    //HAS-594: the start told once the broker confirmed it, the flag stored on the row; the next reading tells nothing
    @Test
    void should_tell_the_start_once_and_store_that_it_was_told() {
        idleDatabase();
        when(repository.save(any()))
            .thenAnswer(invocation -> Mono.just(invocation.<SaunaSession>getArgument(0).withId(9L)));
        final ArgumentCaptor<HouseholdNotification> told = ArgumentCaptor.forClass(HouseholdNotification.class);
        when(notifier.tell(told.capture())).thenReturn(Mono.just(true));

        sut.observe(reading(0, "20.00")).as(StepVerifier::create).verifyComplete();
        sut.observe(reading(1, "23.00")).as(StepVerifier::create).verifyComplete();
        sut.observe(reading(2, "24.00")).as(StepVerifier::create).verifyComplete();

        final SaunaSession started = SaunaSession.started(reading(1, "23.00")).withId(9L);
        assertThat(told.getAllValues()).singleElement().satisfies(notification -> {
            assertThat(notification.getEvent()).isEqualTo(HouseholdEvent.SAUNA_STARTED);
            assertThat(notification.getSubject()).isEqualTo("Sauna");
            assertThat(notification.getDeviceId()).isEqualTo(138L);
            assertThat(notification.getRoom()).isEqualTo(RoomName.SAUNA);
            assertThat(notification.getReminder()).isZero();
            assertThat(notification.getTemperature()).isEqualTo(23.0);
            //18:01 in the house
            assertThat(notification.getOccurredAt()).isEqualTo(LocalDateTime.of(2026, 12, 10, 18, 1));
        });
        verify(repository).save(started.toldOf(Notice.STARTED));
        assertThat(sut.open()).hasValueSatisfying(open -> assertThat(open.told()).containsExactly(Notice.STARTED));
    }

    //a message the broker did not confirm is not marked: tried again with the next reading
    @Test
    void should_tell_again_with_the_next_reading_what_the_broker_did_not_confirm() {
        idleDatabase();
        when(repository.save(any()))
            .thenAnswer(invocation -> Mono.just(invocation.<SaunaSession>getArgument(0).withId(9L)));
        when(notifier.tell(any())).thenReturn(Mono.just(false), Mono.just(true));

        sut.observe(reading(0, "20.00")).as(StepVerifier::create).verifyComplete();
        sut.observe(reading(1, "23.00")).as(StepVerifier::create).verifyComplete();
        assertThat(sut.open()).hasValueSatisfying(open -> assertThat(open.told()).isEmpty());

        sut.observe(reading(2, "23.00")).as(StepVerifier::create).verifyComplete();

        verify(notifier, times(2)).tell(any());
        assertThat(sut.open()).hasValueSatisfying(open -> assertThat(open.told()).containsExactly(Notice.STARTED));
    }

    //a start the broker did not confirm: its readiness waits for it - never ready before started
    @Test
    void should_tell_nothing_after_a_message_the_broker_did_not_confirm() {
        final SaunaSession open = new SaunaSession(5L, EVENING.minusSeconds(3600), new BigDecimal("2.31"),
            EVENING.minusSeconds(1800), new BigDecimal("90.00"), EVENING.minusSeconds(600), null, null);
        when(repository.open()).thenReturn(Mono.just(open));
        when(repository.readingsSince(any())).thenReturn(Flux.empty());
        final ArgumentCaptor<HouseholdNotification> told = ArgumentCaptor.forClass(HouseholdNotification.class);
        when(notifier.tell(told.capture())).thenReturn(Mono.just(false));

        sut.observe(reading(0, "85.00")).as(StepVerifier::create).verifyComplete();

        assertThat(told.getAllValues()).extracting(HouseholdNotification::getEvent)
            .containsExactly(HouseholdEvent.SAUNA_STARTED);
        verify(repository, never()).save(any());
    }

    //no new maximum for 20 min while heating: told with the reading that showed the stall
    @Test
    void should_tell_a_stall_with_the_reading_that_showed_it() {
        final SaunaSession open = new SaunaSession(5L, EVENING.minusSeconds(3600), new BigDecimal("2.31"), null,
            new BigDecimal("40.00"), EVENING.minus(Duration.ofMinutes(25)), null, null, Set.of(Notice.STARTED));
        when(repository.open()).thenReturn(Mono.just(open));
        when(repository.readingsSince(any())).thenReturn(Flux.empty());
        when(repository.save(any())).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        final ArgumentCaptor<HouseholdNotification> told = ArgumentCaptor.forClass(HouseholdNotification.class);
        when(notifier.tell(told.capture())).thenReturn(Mono.just(true));

        sut.observe(reading(0, "39.50")).as(StepVerifier::create).verifyComplete();

        assertThat(told.getAllValues()).singleElement().satisfies(notification -> {
            assertThat(notification.getEvent()).isEqualTo(HouseholdEvent.SAUNA_HEATING_STALLED);
            assertThat(notification.getTemperature()).isEqualTo(39.5);
            //18:00 in the house
            assertThat(notification.getOccurredAt()).isEqualTo(LocalDateTime.of(2026, 12, 10, 18, 0));
        });
        verify(repository).save(open.toldOf(Notice.STALLED));
    }

    //after a restart: what the row says was told is never told again
    @Test
    void should_tell_nothing_the_row_says_was_told() {
        final SaunaSession open = new SaunaSession(5L, EVENING.minusSeconds(3600), new BigDecimal("2.31"),
            EVENING.minusSeconds(1800), new BigDecimal("90.00"), EVENING.minusSeconds(600), null, null,
            Set.of(Notice.STARTED, Notice.READY));
        when(repository.open()).thenReturn(Mono.just(open));
        when(repository.readingsSince(any())).thenReturn(Flux.empty());

        sut.observe(reading(0, "85.00")).as(StepVerifier::create).verifyComplete();

        verify(notifier, never()).tell(any());
    }

    //told all the same: kept as told in memory, never told twice by this pod, the flag written with the next change
    @Test
    void should_keep_a_told_message_whose_flag_was_not_stored() {
        final SaunaSession open = new SaunaSession(5L, EVENING.minusSeconds(600), new BigDecimal("2.31"), null,
            new BigDecimal("40.00"), EVENING.minusSeconds(60), null, null, Set.of(Notice.STARTED));
        when(repository.open()).thenReturn(Mono.just(open));
        when(repository.readingsSince(any())).thenReturn(Flux.empty());
        //the readiness stored, the flag not, the next peak stored
        when(repository.save(any())).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)))
            .thenReturn(Mono.error(new IllegalStateException("connection lost")))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        when(notifier.tell(any())).thenReturn(Mono.just(true));

        sut.observe(reading(0, "66.00")).as(StepVerifier::create).verifyComplete();

        assertThat(warnings()).contains("The household was told sauna ready of the session of the sauna, its flag is "
            + "stored with the next change: java.lang.IllegalStateException: connection lost");
        assertThat(sut.open()).hasValueSatisfying(known -> assertThat(known.told())
            .containsExactlyInAnyOrder(Notice.STARTED, Notice.READY));

        sut.observe(reading(1, "67.00")).as(StepVerifier::create).verifyComplete();

        verify(notifier, times(1)).tell(any());
        verify(repository).save(open.readyAt(reading(0, "66.00").at()).withPeak(reading(1, "67.00"))
            .toldOf(Notice.READY));
    }

    //HAS-605: a report of the door kept for the open session, and the session ended by its silence with the next reading
    @Test
    void should_end_the_open_session_by_the_silence_of_the_door() {
        final SaunaSession open = new SaunaSession(5L, EVENING.minusSeconds(3600), new BigDecimal("2.31"),
            EVENING.minusSeconds(1800), new BigDecimal("90.00"), EVENING.minusSeconds(1800), null, null);
        when(repository.open()).thenReturn(Mono.just(open));
        when(repository.readingsSince(any())).thenReturn(Flux.empty());
        when(repository.save(any())).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        sut.observe(reading(0, "89.00")).as(StepVerifier::create).verifyComplete();

        sut.heard(EVENING.plusSeconds(90)).as(StepVerifier::create).verifyComplete();
        sut.observe(reading(46, "85.00")).as(StepVerifier::create).verifyComplete();
        assertThat(sut.open()).isPresent();
        sut.observe(reading(47, "85.00")).as(StepVerifier::create).verifyComplete();

        assertThat(sut.open()).isEmpty();
        verify(repository).save(open.endedAt(EVENING.plusSeconds(90), EndedBy.DOOR));
    }

    //after a restart the last stored report of the door counts for the open session it came in
    @Test
    void should_read_back_the_last_report_of_the_door_of_the_open_session() {
        final SaunaSession open = new SaunaSession(5L, EVENING.minusSeconds(3600), new BigDecimal("2.31"),
            EVENING.minusSeconds(3000), new BigDecimal("90.00"), EVENING.minusSeconds(3000), null, null);
        when(repository.open()).thenReturn(Mono.just(open));
        when(repository.readingsSince(any())).thenReturn(Flux.empty());
        when(doorRepository.last()).thenReturn(Mono.just(new DoorReport(DoorState.CLOSED, EVENING.minusSeconds(2400))));
        when(repository.save(any())).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        sut.observe(reading(0, "85.00")).as(StepVerifier::create).verifyComplete();
        assertThat(sut.open()).isPresent();
        sut.observe(reading(5, "85.00")).as(StepVerifier::create).verifyComplete();

        assertThat(sut.open()).isEmpty();
        verify(repository).save(open.endedAt(EVENING.minusSeconds(2400), EndedBy.DOOR));
    }

    //before the sessions are known a report is left to the read back, which finds it stored
    @Test
    void should_leave_a_report_to_the_read_back_while_the_sessions_are_not_known() {
        sut.heard(EVENING).as(StepVerifier::create).verifyComplete();

        assertThat(sut.isKnown()).isFalse();
        verify(repository, never()).open();
    }

    private void idleDatabase() {
        when(repository.open()).thenReturn(Mono.empty());
        when(repository.rearmable(new BigDecimal("50"))).thenReturn(Mono.empty());
        when(repository.readingsSince(any())).thenReturn(Flux.empty());
    }

    private static CabinReading reading(final int minute, final String celsius) {
        return new CabinReading(new BigDecimal(celsius), EVENING.plus(Duration.ofMinutes(minute)));
    }

    private List<String> infos() {
        return messages(Level.INFO);
    }

    private List<String> warnings() {
        return messages(Level.WARN);
    }

    private List<String> messages(final Level level) {
        return logs.list.stream()
            .filter(event -> event.getLevel() == level)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }
}
