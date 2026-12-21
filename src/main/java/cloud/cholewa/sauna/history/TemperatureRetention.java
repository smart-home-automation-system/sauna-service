package cloud.cholewa.sauna.history;

import cloud.cholewa.commons.scheduling.ScheduledPass;
import cloud.cholewa.sauna.config.HistoryProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

//Every night at 03:40 house time the rows older than sauna.history.retention (a year) are deleted - of the cabin
//(HAS-592) and of the vestibule (HAS-603), one table after the other. The pass is built anew for every run
//(ScheduledPass), so "now" is read when it runs. A failed delete is a WARN, does not keep the other table from its
//delete, and is tried again the next night. Scheduling is off under the test profile
@Slf4j
@Component
@RequiredArgsConstructor
public class TemperatureRetention {

    //one DELETE of the rows of a day a table - a pass beyond a quarter of an hour is hung, and ends there
    static final Duration LIMIT = Duration.ofMinutes(15);

    private final TemperatureRepository repository;
    private final HistoryProperties properties;
    private final Clock clock;

    @Scheduled(cron = "0 40 3 * * *")
    Mono<Void> purge() {
        return ScheduledPass.bounded("temperature retention", LIMIT, this::purgeOnce);
    }

    Mono<Void> purgeOnce() {
        return Mono.fromSupplier(this::retentionStart)
            .flatMapMany(this::deleteEveryBefore)
            .then();
    }

    private LocalDateTime retentionStart() {
        return LocalDateTime.now(clock).minus(properties.retention());
    }

    private Flux<Void> deleteEveryBefore(final LocalDateTime before) {
        return Flux.fromArray(TemperatureSeries.values())
            .concatMap(series -> deleteBefore(series, before));
    }

    private Mono<Void> deleteBefore(final TemperatureSeries series, final LocalDateTime before) {
        return repository.deleteOlderThan(series, before)
            .doOnNext(deleted -> log.info("{} temperatures measured before {} deleted: {}", series.place(), before,
                deleted))
            .then()
            .onErrorResume(failure -> notDeleted(series, failure));
    }

    private static Mono<Void> notDeleted(final TemperatureSeries series, final Throwable failure) {
        log.warn("The {} temperatures past the retention could not be deleted, tried again tomorrow: {}",
            series.place(), failure.toString());
        return Mono.empty();
    }
}
