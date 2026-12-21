package cloud.cholewa.sauna.history;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Stores the readings of a temperature - the cabin (HAS-592) and the vestibule (HAS-603), each series on its own: a
 * reading is stored when it differs from the last stored one of its series by {@link #CHANGE} or more, or when
 * {@link #REPEAT_AFTER} passed since that row - a poll every 30 s would otherwise store 2880 rows a day. The last stored
 * reading of each series lives in memory, so a new pod stores its first reading at once.
 * <p>
 * The database never fails nor stalls the pass that read it: the store is bounded at {@link #LIMIT} and swallows every
 * error, and after a store that failed the next reading of that series is stored whatever it is. A store cut by the
 * bound may have been carried out: the next pass stores again, a duplicate row the history averages away.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TemperatureRecorder {

    static final BigDecimal CHANGE = new BigDecimal("0.2");
    static final Duration REPEAT_AFTER = Duration.ofMinutes(10);
    //one insert, a round trip; well below the bound of the pass (CabinProbe.LIMIT)
    static final Duration LIMIT = Duration.ofSeconds(5);

    private final TemperatureRepository repository;
    private final Clock clock;

    private final Map<TemperatureSeries, Track> tracks = tracks();

    /** A reading of a series: the temperature and when it was measured. */
    private record Stored(BigDecimal celsius, Instant at) {
    }

    /** What a series remembers: its last stored reading (null until the first), and whether its last store failed. */
    private record Track(AtomicReference<Stored> stored, AtomicBoolean failing) {
    }

    //deferred by Mono.just: the reading is the one of this pass
    public Mono<Void> store(final TemperatureSeries series, final BigDecimal celsius, final Instant at) {
        final Track track = tracks.get(series);
        return Mono.just(new Stored(celsius, at))
            .filter(reading -> due(track, reading))
            .flatMap(reading -> insert(series, track, reading))
            .timeout(LIMIT)
            .onErrorResume(failure -> notStored(series, track, failure));
    }

    //after a failed store the next reading is stored whatever it is: a change the failed one carried would otherwise be
    //lost when the next reading came back within CHANGE of the last row
    private static boolean due(final Track track, final Stored reading) {
        final Stored last = track.stored().get();
        return last == null || track.failing().get()
            || reading.celsius().subtract(last.celsius()).abs().compareTo(CHANGE) >= 0
            || !reading.at().isBefore(last.at().plus(REPEAT_AFTER));
    }

    private Mono<Void> insert(final TemperatureSeries series, final Track track, final Stored reading) {
        return repository.insert(series, reading.celsius(), LocalDateTime.ofInstant(reading.at(), clock.getZone()))
            .doOnSuccess(done -> stored(series, track, reading));
    }

    private static void stored(final TemperatureSeries series, final Track track, final Stored reading) {
        track.stored().set(reading);
        if (track.failing().compareAndSet(true, false)) {
            log.info("The {} temperature is stored again", series.place());
        }
    }

    private static Mono<Void> notStored(final TemperatureSeries series, final Track track, final Throwable failure) {
        if (track.failing().compareAndSet(false, true)) {
            log.warn("The {} temperature was not stored, tried again with the next pass: {}", series.place(),
                failure.toString());
        } else {
            log.debug("The {} temperature was not stored again: {}", series.place(), failure.toString());
        }
        return Mono.empty();
    }

    private static Map<TemperatureSeries, Track> tracks() {
        final Map<TemperatureSeries, Track> tracks = new EnumMap<>(TemperatureSeries.class);
        for (final TemperatureSeries series : TemperatureSeries.values()) {
            tracks.put(series, new Track(new AtomicReference<>(), new AtomicBoolean()));
        }
        return tracks;
    }
}
