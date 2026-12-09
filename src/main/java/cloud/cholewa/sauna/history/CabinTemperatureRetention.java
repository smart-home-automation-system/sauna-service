package cloud.cholewa.sauna.history;

import cloud.cholewa.commons.scheduling.ScheduledPass;
import cloud.cholewa.sauna.config.HistoryProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

//Every night at 03:40 house time the rows of cabin_temperature older than sauna.history.retention (a year) are deleted
//(HAS-592). The pass is built anew for every run (ScheduledPass), so "now" is read when it runs. A failed delete is a
//WARN and is tried again the next night. Scheduling is off under the test profile
@Slf4j
@Component
@RequiredArgsConstructor
public class CabinTemperatureRetention {

    //one DELETE of the rows of a day - a pass beyond a quarter of an hour is hung, and ends there
    static final Duration LIMIT = Duration.ofMinutes(15);

    private final CabinTemperatureRepository repository;
    private final HistoryProperties properties;
    private final Clock clock;

    @Scheduled(cron = "0 40 3 * * *")
    Mono<Void> purge() {
        return ScheduledPass.bounded("cabin temperature retention", LIMIT, this::purgeOnce);
    }

    Mono<Void> purgeOnce() {
        return Mono.fromSupplier(this::retentionStart)
            .flatMap(this::deleteBefore)
            .onErrorResume(this::notDeleted);
    }

    private LocalDateTime retentionStart() {
        return LocalDateTime.now(clock).minus(properties.retention());
    }

    private Mono<Void> deleteBefore(final LocalDateTime before) {
        return repository.deleteOlderThan(before)
            .doOnNext(deleted -> log.info("Cabin temperatures measured before {} deleted: {}", before, deleted))
            .then();
    }

    private Mono<Void> notDeleted(final Throwable failure) {
        log.warn("The cabin temperatures past the retention could not be deleted, tried again tomorrow: {}",
            failure.toString());
        return Mono.empty();
    }
}
