package cloud.cholewa.sauna.history;

import cloud.cholewa.sauna.probe.CabinReading;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Stores the readings of the cabin (HAS-592): a reading is stored when it differs from the last stored one by
 * {@link #CHANGE} or more, or when {@link #REPEAT_AFTER} passed since that row - a poll every 30 s would otherwise store
 * 2880 rows a day. The last stored reading lives in memory, so a new pod stores its first reading at once.
 * <p>
 * The database never fails nor stalls the pass of the probe: the store is bounded at {@link #LIMIT} and swallows every
 * error, and after a store that failed the next reading is stored whatever it is. A store cut by
 * the bound may have been carried out: the next pass stores again, a duplicate row the history averages away.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CabinTemperatureRecorder {

    static final BigDecimal CHANGE = new BigDecimal("0.2");
    static final Duration REPEAT_AFTER = Duration.ofMinutes(10);
    //one insert, a round trip; well below the bound of the pass (CabinProbe.LIMIT)
    static final Duration LIMIT = Duration.ofSeconds(5);

    private final CabinTemperatureRepository repository;
    private final Clock clock;

    //the reading of the last row this pod stored; null until the first
    private final AtomicReference<CabinReading> stored = new AtomicReference<>();
    //the last store failed - the first failure is a WARN, its end an INFO
    private final AtomicBoolean failing = new AtomicBoolean();

    //deferred by Mono.just: the reading is the one of this pass
    public Mono<Void> record(final CabinReading reading) {
        return Mono.just(reading)
            .filter(this::due)
            .flatMap(this::insert)
            .timeout(LIMIT)
            .onErrorResume(this::notStored);
    }

    //after a failed store the next reading is stored whatever it is: a change the failed one carried would otherwise be
    //lost when the next reading came back within CHANGE of the last row
    private boolean due(final CabinReading reading) {
        final CabinReading last = stored.get();
        return last == null || failing.get()
            || reading.celsius().subtract(last.celsius()).abs().compareTo(CHANGE) >= 0
            || !reading.at().isBefore(last.at().plus(REPEAT_AFTER));
    }

    private Mono<Void> insert(final CabinReading reading) {
        return repository.insert(reading.celsius(), LocalDateTime.ofInstant(reading.at(), clock.getZone()))
            .doOnSuccess(done -> stored(reading));
    }

    private void stored(final CabinReading reading) {
        stored.set(reading);
        if (failing.compareAndSet(true, false)) {
            log.info("The cabin temperature is stored again");
        }
    }

    private Mono<Void> notStored(final Throwable failure) {
        if (failing.compareAndSet(false, true)) {
            log.warn("The cabin temperature was not stored, tried again with the next pass: {}", failure.toString());
        } else {
            log.debug("The cabin temperature was not stored again: {}", failure.toString());
        }
        return Mono.empty();
    }
}
