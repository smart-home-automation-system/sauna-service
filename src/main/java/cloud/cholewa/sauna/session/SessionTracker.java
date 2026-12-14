package cloud.cholewa.sauna.session;

import cloud.cholewa.home.model.HouseholdNotification;
import cloud.cholewa.home.model.RoomName;
import cloud.cholewa.sauna.config.SessionProperties;
import cloud.cholewa.sauna.door.DoorReport;
import cloud.cholewa.sauna.door.DoorReportRepository;
import cloud.cholewa.sauna.error.NoSessionException;
import cloud.cholewa.sauna.household.HouseholdNotifier;
import cloud.cholewa.sauna.probe.CabinReading;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The sessions of the sauna as they happen (HAS-593): every reading of the cabin probe through {@link SessionRules}, a
 * changed session stored in sauna_session, and the end from the dashboard. One change at a time ({@link SerialLane}), and
 * a change is kept in memory only once it is stored. After a write that failed or was cut off, what the rules know is
 * forgotten and read back from the database with the next reading, which decides again (the start rule still holds
 * within its window, the cabin is still below the bound) - the database, with its one open row, is never contradicted.
 * <p>
 * What the rules know lives in memory, read back from the database before the first change of the pod - the open
 * session, the last one that may be reopened and the stored readings of the windows - so a restart neither loses nor
 * doubles a session. Until that read succeeded the service knows no session; it is tried again with the next reading.
 * <p>
 * After each reading, in a turn of the lane of its own, the household is told what is due of the open session
 * ({@link SessionRules#due}, HAS-594): each notice once a session, marked told in memory once the broker confirmed it
 * and stored on the row - a flag whose write failed is written with the next change of the row (the update never
 * clears one). A notice the broker did not confirm is tried again with the next reading. A told notice whose flag never
 * reached the database (a write failed, then the pod restarted or a store failed before the next change) is told once
 * more - a duplicate, never a silence.
 * <p>
 * A reading never fails nor stalls the pass of the probe: the sessions bounded at {@link #LIMIT}, the notices at
 * {@link #TELL_LIMIT}, every error logged and swallowed.
 * <p>
 * A report of the entrance door (HAS-605) is kept for the open session in a turn of the lane ({@link #heard}); it ends
 * nothing by itself - the end by the door is decided with the next reading. While the sessions are not known it is
 * left out: the read back takes the last stored report of the door.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionTracker {

    //a read back of four statements after a start, or one write - well below the bound of the pass of the probe
    static final Duration LIMIT = Duration.ofSeconds(5);
    //at most two notices of a few seconds each (a write of a flag cut off is stored with the next change of the row);
    //with the read, LIMIT and the notice of the silence monitor within the bound of the pass of the probe
    static final Duration TELL_LIMIT = Duration.ofSeconds(6);

    //the household notification of the sauna: told as "Sauna" whatever the subject; the cabin probe in the registry
    static final String SUBJECT = "Sauna";
    static final long PROBE_DEVICE_ID = 138L;

    private final SessionRules rules;
    private final ReadyForecast forecast;
    private final SessionRepository repository;
    private final DoorReportRepository doorRepository;
    private final SessionProperties properties;
    private final HouseholdNotifier notifier;
    private final Clock clock;

    private final SerialLane lane = new SerialLane();
    //null until the database was read after the start of the pod
    private final AtomicReference<Tracking> tracking = new AtomicReference<>();

    //deferred by the lane: the reading is the one of this pass
    public Mono<Void> observe(final CabinReading reading) {
        return lane.run(() -> follow(reading))
            .timeout(LIMIT)
            .onErrorResume(this::notTracked)
            .then(tellDue(reading));
    }

    //the open session closed now by something outside the cabin; NoSessionException without one. A failed store is the
    //caller's error - the session stays open
    public Mono<SaunaSession> end(final EndedBy by) {
        return lane.run(() -> endNow(by));
    }

    //a report of the entrance door at this time (HAS-605): kept for the open session; never fails. Its own work is in
    //memory - the bound covers the wait for a pass of the probe before it in the lane, which is bounded by both of its
    //limits
    public Mono<Void> heard(final Instant at) {
        return lane.run(() -> Mono.fromRunnable(() -> tracking.updateAndGet(known -> heardBy(known, at))))
            .timeout(LIMIT.plus(TELL_LIMIT))
            .onErrorResume(this::notHeard)
            .then();
    }

    //the open session as this pod knows it; empty while idle and before the database was read
    public Optional<SaunaSession> open() {
        return Optional.ofNullable(tracking.get()).map(Tracking::open);
    }

    //when the open session is expected to be ready (HAS-602), from the readings this pod holds; empty while there is none
    //to say, and before the database was read
    public Optional<Instant> readyForecast() {
        return Optional.ofNullable(tracking.get()).flatMap(forecast::of);
    }

    //whether this pod knows its sessions: false before the database was read, and after a write that failed until it is
    //read back - an empty open() then says nothing (the automation of the preheat waits, HAS-596)
    public boolean isKnown() {
        return tracking.get() != null;
    }

    //whether the sessions are known, the open one and the last one ended that a rise may reopen, from one read of the
    //state (the lights, HAS-606)
    public KnownSessions sessions() {
        final Tracking known = tracking.get();
        return known == null
            ? new KnownSessions(false, null, null)
            : new KnownSessions(true, known.open(), known.rearmable());
    }

    //deferred by the lane: what is due is read from what the reading left
    private Mono<Void> tellDue(final CabinReading reading) {
        return lane.run(() -> tellAll(reading))
            .timeout(TELL_LIMIT)
            .onErrorResume(this::notTold);
    }

    //one after the other, in the order of the rules, and none after one not told: a start before its readiness
    private Mono<Void> tellAll(final CabinReading reading) {
        return Mono.justOrEmpty(tracking.get())
            .flatMapMany(known -> due(known, reading))
            .concatMap(notice -> tell(notice, reading))
            .takeWhile(Boolean::booleanValue)
            .then();
    }

    private Flux<Notice> due(final Tracking known, final CabinReading reading) {
        return Flux.fromIterable(rules.due(known, reading.at()));
    }

    //true once told; the open session as memory holds it now - a notice before it may have changed it
    private Mono<Boolean> tell(final Notice notice, final CabinReading reading) {
        return Mono.justOrEmpty(open())
            .filterWhen(session -> notifier.tell(notification(notice, session, reading)))
            .flatMap(session -> told(session, notice))
            .defaultIfEmpty(false);
    }

    private Mono<Boolean> told(final SaunaSession session, final Notice notice) {
        final SaunaSession told = session.toldOf(notice);
        tracking.updateAndGet(known -> known != null ? known.stored(told) : null);
        return repository.save(told)
            .thenReturn(true)
            .onErrorResume(failure -> toldNotStored(notice, failure));
    }

    //told all the same: kept in memory, and the flag goes to the database with the next change of the row
    private Mono<Boolean> toldNotStored(final Notice notice, final Throwable failure) {
        log.warn("The household was told {} of the session of the sauna, its flag is stored with the next change: {}",
            notice.event().getValue(), failure.toString());
        return Mono.just(true);
    }

    private Mono<Void> notTold(final Throwable failure) {
        log.warn("The household was not told of the session of the sauna this time, tried again with the next reading: "
            + "{}", failure.toString());
        return Mono.empty();
    }

    //the cabin at the event: the reading of the start, or the one that showed it ready or stalled
    private HouseholdNotification notification(final Notice notice, final SaunaSession session,
                                               final CabinReading reading) {
        final boolean started = notice == Notice.STARTED;
        final Instant at = switch (notice) {
            case STARTED -> session.startedAt();
            case READY -> session.readyAt();
            case STALLED -> reading.at();
        };
        return HouseholdNotification.builder()
            .event(notice.event())
            .subject(SUBJECT)
            .deviceId(PROBE_DEVICE_ID)
            .occurredAt(LocalDateTime.ofInstant(at, clock.getZone()))
            .reminder(0)
            .room(RoomName.SAUNA)
            .temperature((started ? session.startTemperature() : reading.celsius()).doubleValue())
            .build();
    }

    private Mono<Void> follow(final CabinReading reading) {
        return known()
            .map(known -> rules.next(known, reading))
            .flatMap(this::apply);
    }

    private Mono<SaunaSession> endNow(final EndedBy by) {
        return known().flatMap(known -> endOf(known, by));
    }

    private Mono<SaunaSession> endOf(final Tracking known, final EndedBy by) {
        return Mono.just(rules.end(known, clock.instant(), by))
            .filter(step -> step.changed() != null)
            .switchIfEmpty(Mono.error(NoSessionException::new))
            .flatMap(this::store);
    }

    private Mono<Tracking> known() {
        return Mono.justOrEmpty(tracking.get())
            .switchIfEmpty(Mono.defer(this::restore));
    }

    //one statement after the other: the pool has two connections and the history of the probe stores meanwhile
    private Mono<Tracking> restore() {
        return repository.open()
            .flatMap(open -> restoreWith(open, null))
            .switchIfEmpty(Mono.defer(this::restoreIdle))
            .doOnNext(this::restored);
    }

    private Mono<Tracking> restoreIdle() {
        return repository.rearmable(properties.rearmBelow())
            .flatMap(rearmable -> restoreWith(null, rearmable))
            .switchIfEmpty(Mono.defer(() -> restoreWith(null, null)));
    }

    //never empty
    private Mono<Tracking> restoreWith(final SaunaSession open, final SaunaSession rearmable) {
        final Duration window = properties.startWithin().compareTo(properties.endAfter()) > 0
            ? properties.startWithin()
            : properties.endAfter();
        return repository.readingsSince(clock.instant().minus(window))
            .collectList()
            .flatMap(readings -> restoreFrom(open, rearmable, readings));
    }

    //the last report of the door, read only for an open session - after the readings, one statement after the other
    private Mono<Tracking> restoreFrom(final SaunaSession open, final SaunaSession rearmable,
                                       final List<CabinReading> readings) {
        return Mono.justOrEmpty(open)
            .flatMap(session -> doorRepository.last())
            .map(DoorReport::at)
            .map(Optional::of)
            .defaultIfEmpty(Optional.empty())
            .map(lastDoor -> rules.restore(open, rearmable, readings, lastDoor.orElse(null), clock.instant()));
    }

    //unknown stays unknown: the read back takes the stored report
    private static Tracking heardBy(final Tracking known, final Instant at) {
        return known != null ? known.heard(at) : null;
    }

    private Mono<Void> notHeard(final Throwable failure) {
        log.warn("A report of the entrance door was not kept for the session of the sauna: {}", failure.toString());
        return Mono.empty();
    }

    private void restored(final Tracking restored) {
        tracking.set(restored);
        log.info("The sessions of the sauna read back: {}", restored.open() != null
            ? "open since " + restored.open().startedAt()
            : "none open");
    }

    private Mono<Void> apply(final Step step) {
        return Mono.just(step)
            .filter(changing -> changing.changed() != null)
            .flatMap(this::storeOrKeep)
            .switchIfEmpty(Mono.fromRunnable(() -> tracking.set(step.next())))
            .then();
    }

    //never empty
    private Mono<Step> storeOrKeep(final Step step) {
        return store(step)
            .thenReturn(step)
            .onErrorResume(failure -> notStored(step, failure));
    }

    //a write that failed or was cancelled (the end by hand of a request given up) may have been carried out all the same:
    //what the rules know is forgotten and read back from the database before the next change, never guessed
    private Mono<SaunaSession> store(final Step step) {
        final SaunaSession before = Optional.ofNullable(tracking.get()).map(Tracking::open).orElse(null);
        return repository.save(step.changed())
            .doOnNext(stored -> stored(step, before, stored))
            .doOnError(failure -> tracking.set(null))
            .doOnCancel(() -> tracking.set(null));
    }

    //a new peak alone is a DEBUG line - it is written a few dozen times while the cabin heats
    private void stored(final Step step, final SaunaSession before, final SaunaSession stored) {
        tracking.set(step.next().stored(stored));
        if (before == null || !stored.isOpen() || before.isReady() != stored.isReady()) {
            log.info("The session of the sauna started at {} stored: ready at {}, peak {} C, ended at {} by {}",
                stored.startedAt(), stored.readyAt(), stored.peakTemperature(), stored.endedAt(), stored.endedBy());
        } else {
            log.debug("A new peak of the session of the sauna stored: {} C", stored.peakTemperature());
        }
    }

    private Mono<Step> notStored(final Step step, final Throwable failure) {
        log.warn("A change of the session of the sauna was not stored, read back and decided again with the next "
            + "reading: {}", failure.toString());
        return Mono.just(step);
    }

    //cut by the bound, a write may have been carried out all the same
    private Mono<Void> notTracked(final Throwable failure) {
        tracking.set(null);
        log.warn("The sessions of the sauna were not followed for this reading, read back with the next one: {}",
            failure.toString());
        return Mono.empty();
    }
}
