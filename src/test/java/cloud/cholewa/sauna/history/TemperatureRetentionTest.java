package cloud.cholewa.sauna.history;

import cloud.cholewa.sauna.MovableClock;
import cloud.cholewa.sauna.config.HistoryProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;

import static cloud.cholewa.sauna.history.TemperatureSeries.CABIN;
import static cloud.cholewa.sauna.history.TemperatureSeries.VESTIBULE;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

//The nightly retention of the temperatures (HAS-592, HAS-603): both tables, "now" read when the pass runs, a failure
//swallowed and never in the way of the other table
@ExtendWith(MockitoExtension.class)
class TemperatureRetentionTest {

    //03:40 in Warsaw
    private final MovableClock clock = new MovableClock(Instant.parse("2026-12-09T02:40:00Z"));

    @Mock
    private TemperatureRepository repository;

    //the pass is subscribed every night, the time read anew each time
    @Test
    void should_delete_the_rows_older_than_the_retention_of_both_tables_every_night() {
        when(repository.deleteOlderThan(any(), any())).thenReturn(Mono.just(3L));
        final Mono<Void> purge = sut().purge();

        purge.as(StepVerifier::create).verifyComplete();
        clock.advance(Duration.ofDays(1));
        purge.as(StepVerifier::create).verifyComplete();

        verify(repository).deleteOlderThan(CABIN, LocalDateTime.of(2025, 12, 9, 3, 40));
        verify(repository).deleteOlderThan(VESTIBULE, LocalDateTime.of(2025, 12, 9, 3, 40));
        verify(repository).deleteOlderThan(CABIN, LocalDateTime.of(2025, 12, 10, 3, 40));
        verify(repository).deleteOlderThan(VESTIBULE, LocalDateTime.of(2025, 12, 10, 3, 40));
    }

    //a failed delete of the cabin still lets the vestibule delete, and the pass completes
    @Test
    void should_delete_the_other_table_when_one_delete_fails() {
        when(repository.deleteOlderThan(eq(CABIN), any()))
            .thenReturn(Mono.error(new IllegalStateException("database down")));
        when(repository.deleteOlderThan(eq(VESTIBULE), any())).thenReturn(Mono.just(1L));

        sut().purgeOnce().as(StepVerifier::create).verifyComplete();

        verify(repository).deleteOlderThan(VESTIBULE, LocalDateTime.of(2025, 12, 9, 3, 40));
    }

    private TemperatureRetention sut() {
        return new TemperatureRetention(repository, new HistoryProperties(Duration.ofDays(365)), clock);
    }
}
