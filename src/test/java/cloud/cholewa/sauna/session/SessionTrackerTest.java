package cloud.cholewa.sauna.session;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cloud.cholewa.sauna.MovableClock;
import cloud.cholewa.sauna.config.SessionProperties;
import cloud.cholewa.sauna.error.NoSessionException;
import cloud.cholewa.sauna.probe.CabinReading;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

//The sessions as they happen (HAS-593): read back once from the database, a change kept only once it is stored, what is
//known forgotten after a failed store and read back, the end by hand; the rules themselves are SessionRulesTest
@ExtendWith(MockitoExtension.class)
class SessionTrackerTest {

    private static final Instant EVENING = Instant.parse("2026-12-10T17:00:00Z");
    private static final SessionProperties PROPERTIES = new SessionProperties(new BigDecimal("3"), Duration.ofMinutes(10),
        new BigDecimal("65"), new BigDecimal("62"), Duration.ofMinutes(10), Duration.ofMinutes(90), new BigDecimal("50"));

    @Mock
    private SessionRepository repository;

    private final MovableClock clock = new MovableClock(EVENING);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    private SessionTracker sut;

    @BeforeEach
    void setUp() {
        sut = new SessionTracker(new SessionRules(PROPERTIES), repository, PROPERTIES, clock);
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
