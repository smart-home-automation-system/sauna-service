package cloud.cholewa.sauna.history;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cloud.cholewa.sauna.MovableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;

import static cloud.cholewa.sauna.history.TemperatureSeries.CABIN;
import static cloud.cholewa.sauna.history.TemperatureSeries.VESTIBULE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

//When a reading is stored (HAS-592, HAS-603): a change of 0.2 C or more, or 10 min after the last row of its series;
//each series on its own; the database never fails the pass that read it
@ExtendWith(MockitoExtension.class)
class TemperatureRecorderTest {

    //20:00 in Warsaw
    private final MovableClock clock = new MovableClock(Instant.parse("2026-12-09T19:00:00Z"));
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @Mock
    private TemperatureRepository repository;

    private TemperatureRecorder sut;

    @BeforeEach
    void setUp() {
        sut = new TemperatureRecorder(repository, clock);
        logs.start();
        ((Logger) LoggerFactory.getLogger(TemperatureRecorder.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(TemperatureRecorder.class)).detachAppender(logs);
    }

    //the first reading of a pod is stored at once, with the wall-clock time of the house
    @Test
    void should_store_the_first_reading_with_the_local_time() {
        when(repository.insert(any(), any(), any())).thenReturn(Mono.empty());

        store(CABIN, "21.50");

        verify(repository).insert(CABIN, new BigDecimal("21.50"), LocalDateTime.of(2026, 12, 9, 20, 0));
    }

    @Test
    void should_store_a_change_of_two_tenths_or_more_up_and_down() {
        when(repository.insert(any(), any(), any())).thenReturn(Mono.empty());

        storeAndWait(CABIN, "21.50");
        storeAndWait(CABIN, "21.69");
        storeAndWait(CABIN, "21.70");
        storeAndWait(CABIN, "21.51");
        storeAndWait(CABIN, "21.50");

        verify(repository).insert(CABIN, new BigDecimal("21.50"), LocalDateTime.of(2026, 12, 9, 20, 0));
        verify(repository).insert(CABIN, new BigDecimal("21.70"), LocalDateTime.of(2026, 12, 9, 20, 2));
        verify(repository).insert(CABIN, new BigDecimal("21.50"), LocalDateTime.of(2026, 12, 9, 20, 4));
        verifyNoMoreInteractions(repository);
    }

    //the same temperature again once 10 min passed since the last row - the history of a cold sauna has no gap
    @Test
    void should_store_the_same_temperature_again_after_ten_minutes() {
        when(repository.insert(any(), any(), any())).thenReturn(Mono.empty());
        store(CABIN, "21.50");

        clock.advance(Duration.ofMinutes(9).plusSeconds(59));
        store(CABIN, "21.50");
        clock.advance(Duration.ofSeconds(1));
        store(CABIN, "21.50");

        verify(repository, times(2)).insert(any(), any(), any());
    }

    //the vestibule has rows of its own: a reading of the cabin is not its last row, and the reverse
    @Test
    void should_keep_each_series_on_its_own() {
        when(repository.insert(any(), any(), any())).thenReturn(Mono.empty());

        store(CABIN, "21.50");
        store(VESTIBULE, "21.50");
        store(VESTIBULE, "21.60");
        store(CABIN, "21.60");

        verify(repository).insert(CABIN, new BigDecimal("21.50"), LocalDateTime.of(2026, 12, 9, 20, 0));
        verify(repository).insert(VESTIBULE, new BigDecimal("21.50"), LocalDateTime.of(2026, 12, 9, 20, 0));
        verifyNoMoreInteractions(repository);
    }

    //a store that failed is a WARN once, never an error of the pass; the next reading is stored, and its return logged
    @Test
    void should_store_with_the_next_reading_after_a_failed_store() {
        when(repository.insert(any(), any(), any()))
            .thenReturn(Mono.error(new IllegalStateException("database down")))
            .thenReturn(Mono.error(new IllegalStateException("database down")))
            .thenReturn(Mono.empty());

        storeAndWait(VESTIBULE, "21.50");
        storeAndWait(VESTIBULE, "21.50");
        storeAndWait(VESTIBULE, "21.50");

        verify(repository, times(3)).insert(eq(VESTIBULE), any(), any());
        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.WARN)
            .extracting(ILoggingEvent::getFormattedMessage)
            .containsExactly("The vestibule temperature was not stored, tried again with the next pass: "
                + "java.lang.IllegalStateException: database down");
        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.INFO)
            .extracting(ILoggingEvent::getFormattedMessage)
            .containsExactly("The vestibule temperature is stored again");
    }

    //the change the failed reading carried is not lost: the next reading is stored even when it is back near the last row
    @Test
    void should_store_the_next_reading_after_a_failed_store_whatever_it_is() {
        when(repository.insert(any(), any(), any()))
            .thenReturn(Mono.empty())
            .thenReturn(Mono.error(new IllegalStateException("database down")))
            .thenReturn(Mono.empty());

        storeAndWait(CABIN, "60.00");
        storeAndWait(CABIN, "60.30");
        storeAndWait(CABIN, "60.10");
        storeAndWait(CABIN, "60.10");

        verify(repository).insert(CABIN, new BigDecimal("60.00"), LocalDateTime.of(2026, 12, 9, 20, 0));
        verify(repository).insert(CABIN, new BigDecimal("60.30"), LocalDateTime.of(2026, 12, 9, 20, 1));
        verify(repository).insert(CABIN, new BigDecimal("60.10"), LocalDateTime.of(2026, 12, 9, 20, 2));
        verifyNoMoreInteractions(repository);
    }

    //a database that hangs: the pass goes on after LIMIT
    @Test
    void should_never_stall_the_pass_on_a_store_that_hangs() {
        when(repository.insert(any(), any(), any())).thenReturn(Mono.never());

        StepVerifier.withVirtualTime(() -> sut.store(CABIN, new BigDecimal("21.50"), clock.instant()))
            .thenAwait(TemperatureRecorder.LIMIT)
            .verifyComplete();

        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.WARN).hasSize(1);
    }

    private void store(final TemperatureSeries series, final String celsius) {
        sut.store(series, new BigDecimal(celsius), clock.instant()).as(StepVerifier::create).verifyComplete();
    }

    private void storeAndWait(final TemperatureSeries series, final String celsius) {
        store(series, celsius);
        clock.advance(Duration.ofMinutes(1));
    }
}
