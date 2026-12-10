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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

//The nightly retention of the cabin temperature (HAS-592): "now" read when the pass runs, a failure swallowed
@ExtendWith(MockitoExtension.class)
class CabinTemperatureRetentionTest {

    //03:40 in Warsaw
    private final MovableClock clock = new MovableClock(Instant.parse("2026-12-09T02:40:00Z"));

    @Mock
    private CabinTemperatureRepository repository;

    //the pass is subscribed every night, the time read anew each time
    @Test
    void should_delete_the_rows_older_than_the_retention_every_night() {
        when(repository.deleteOlderThan(any())).thenReturn(Mono.just(3L));
        final CabinTemperatureRetention sut =
            new CabinTemperatureRetention(repository, new HistoryProperties(Duration.ofDays(365)), clock);
        final Mono<Void> purge = sut.purge();

        purge.as(StepVerifier::create).verifyComplete();
        clock.advance(Duration.ofDays(1));
        purge.as(StepVerifier::create).verifyComplete();

        verify(repository).deleteOlderThan(LocalDateTime.of(2025, 12, 9, 3, 40));
        verify(repository).deleteOlderThan(LocalDateTime.of(2025, 12, 10, 3, 40));
    }

    @Test
    void should_complete_when_the_delete_fails() {
        when(repository.deleteOlderThan(any())).thenReturn(Mono.error(new IllegalStateException("database down")));
        final CabinTemperatureRetention sut =
            new CabinTemperatureRetention(repository, new HistoryProperties(Duration.ofDays(365)), clock);

        sut.purgeOnce().as(StepVerifier::create).verifyComplete();
    }
}
