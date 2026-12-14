package cloud.cholewa.sauna.door;

import cloud.cholewa.sauna.lights.SaunaLights;
import cloud.cholewa.sauna.session.SessionTracker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The entrance door of the sauna building (HAS-605): the Shelly Door/Window 2 (Gen1, battery, not in the registry on
 * purpose) calls {@code GET /home/sauna/events/gen1?event=open|close} on every opening and closing. A report is stored in
 * sauna_door_event, kept in memory for {@code GET /home/sauna} and given to the sessions - the one sign that people still
 * use the sauna ({@code SessionRules}, the end by the door). A store that failed or was cut off is a WARN: the report
 * counts all the same, only a restart before the next one forgets it.
 * <p>
 * No silence is alerted: the sensor speaks only on a move. The last report is read back from the database once after a
 * start of the pod, with the first read of the state - a read that failed is tried again with the next one.
 * <p>
 * An opening lights the door (HAS-606): {@link SaunaLights#doorOpened()} completes at once and lights it on its own.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DoorSensor {

    //one statement - a report is answered within the bound of a request of a device that does not wait for it
    static final Duration STORE_LIMIT = Duration.ofSeconds(5);
    static final Duration READ_LIMIT = Duration.ofSeconds(3);

    private final DoorReportRepository repository;
    private final SessionTracker sessionTracker;
    private final SaunaLights lights;
    private final Clock clock;

    //null until the door reported or its last report was read back
    private final AtomicReference<DoorReport> last = new AtomicReference<>();
    private final AtomicBoolean readBack = new AtomicBoolean();

    //deferred: the time of the report is the time it arrived
    public Mono<Void> report(final DoorState state) {
        return Mono.fromSupplier(() -> new DoorReport(state, clock.instant()))
            .flatMap(this::store)
            .doOnNext(this::keep)
            .flatMap(this::heard)
            .then(Mono.defer(() -> lit(state)));
    }

    //the last report as this pod knows it; empty before the first report and before the read back
    public Optional<DoorReport> last() {
        return Optional.ofNullable(last.get());
    }

    //the last stored report read back once after the start; never fails
    public Mono<Void> readBack() {
        return Mono.fromSupplier(readBack::get)
            .filter(done -> !done)
            .flatMap(notYet -> readLast());
    }

    private Mono<Void> readLast() {
        return repository.last()
            .timeout(READ_LIMIT)
            .doOnNext(this::keep)
            .then(Mono.fromRunnable(() -> readBack.set(true)))
            .onErrorResume(this::notReadBack)
            .then();
    }

    //never fails: the report counts whatever the store did
    private Mono<DoorReport> store(final DoorReport report) {
        return repository.save(report)
            .timeout(STORE_LIMIT)
            .onErrorResume(this::notStored)
            .thenReturn(report);
    }

    private Mono<Void> heard(final DoorReport report) {
        log.info("The entrance door of the sauna reported {}", report.state().getValue());
        return sessionTracker.heard(report.at());
    }

    private Mono<Void> lit(final DoorState state) {
        return Mono.just(state)
            .filter(DoorState.OPEN::equals)
            .flatMap(open -> lights.doorOpened());
    }

    //the later report kept - a read back must not replace a report that arrived meanwhile
    private void keep(final DoorReport report) {
        last.accumulateAndGet(report, (known, given) -> known == null || !given.at().isBefore(known.at())
            ? given
            : known);
    }

    private Mono<Void> notStored(final Throwable failure) {
        log.warn("A report of the entrance door of the sauna was not stored, it counts until a restart: {}",
            failure.toString());
        return Mono.empty();
    }

    private Mono<Void> notReadBack(final Throwable failure) {
        log.warn("The last report of the entrance door of the sauna was not read back, tried again with the next read: "
            + "{}", failure.toString());
        return Mono.empty();
    }
}
