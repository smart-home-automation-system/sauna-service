package cloud.cholewa.sauna.preheat;

import cloud.cholewa.commons.scheduling.ScheduledPass;
import cloud.cholewa.sauna.config.PreheatProperties;
import cloud.cholewa.sauna.error.InvalidStateException;
import cloud.cholewa.sauna.error.PreheatUnreachableException;
import cloud.cholewa.sauna.registry.HouseholdMembers;
import cloud.cholewa.sauna.session.SerialLane;
import cloud.cholewa.sauna.session.SessionTracker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * The preheat of the vestibule (HAS-595): the plug read every 30 s, switched on and off by hand from the dashboard, and
 * a preheat switched on by hand ended after {@code sauna.preheat.without-session} while no session is open; the
 * {@link PreheatGuard} switches off a heater someone else switched on without a timer. The open
 * preheat is a row of sauna_preheat - a restart keeps its reason and start - and is changed only after its store; after
 * a failed, timed-out or cancelled write it is forgotten and read back from the database. The poll and the commands run
 * one at a time through a {@link SerialLane}, so a read never decides on a preheat a command is changing.
 * <p>
 * A preheat ends only by a command, by its time, or with its session (HAS-596) - a plug seen off does not end it: the
 * load shedding of energy-service switches it off and on again, and the end of the preheat must still switch it off.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PreheatControl {

    //a read and a command (connect 3 s and answer 5 s each at most - shelly.client) and two statements - below the
    //delay of 30 s
    static final Duration LIMIT = Duration.ofSeconds(25);

    private final PreheatPlug plug;
    private final PreheatRepository repository;
    private final PreheatProperties properties;
    private final SessionTracker sessions;
    private final HouseholdMembers members;
    private final PreheatGuard guard;
    private final Clock clock;

    private final SerialLane lane = new SerialLane();

    //the open preheat as last stored: empty when none is open, null while it is not known (before the first read of
    //the database, after a failed write)
    private final AtomicReference<Optional<Preheat>> known = new AtomicReference<>();

    @Scheduled(initialDelayString = "PT15S", fixedDelayString = "PT30S")
    Mono<Void> poll() {
        return ScheduledPass.bounded("preheat plug", LIMIT, this::pass);
    }

    //the open preheat as last known - empty while none is open or it is not known yet
    public Optional<Preheat> open() {
        return Optional.ofNullable(known.get()).flatMap(Function.identity());
    }

    //when a preheat by hand ends by itself: while no session is open
    public Optional<Instant> endsAt(final Preheat preheat) {
        return Optional.of(preheat)
            .filter(open -> open.reason() == PreheatReason.MANUAL)
            .filter(open -> sessions.open().isEmpty())
            .map(open -> open.startedAt().plus(properties.withoutSession()));
    }

    //on or off, sent once; the member is checked first (a trace of who pressed, never a role)
    public Mono<Void> command(final String state, final String member) {
        return Mono.fromCallable(() -> wanted(state))
            .flatMap(on -> commandFor(on, member));
    }

    Mono<Void> pass() {
        return lane.run(this::check);
    }

    private Mono<Void> commandFor(final boolean on, final String member) {
        return members.known(member)
            .flatMap(name -> lane.run(() -> switched(on, name)));
    }

    private Mono<Void> switched(final boolean on, final String member) {
        return on ? switchedOn(member) : switchedOff(member);
    }

    private Mono<Void> switchedOn(final String member) {
        return plug.switchOn()
            .onErrorMap(this::notTaken)
            .then(Mono.fromRunnable(() -> log.info("The preheat of the sauna switched on by {}, the plug off by itself "
                + "after {} s at the latest", member, plug.safetySeconds())))
            .then(Mono.defer(() -> opened(member)));
    }

    private Mono<Void> switchedOff(final String member) {
        return plug.switchOff()
            .onErrorMap(this::notTaken)
            .then(Mono.fromRunnable(() -> log.info("The preheat of the sauna switched off by {}", member)))
            .then(Mono.defer(() -> ended(PreheatEnd.MANUAL)));
    }

    //an on while a preheat is open only re-armed the timer of the plug: the open one keeps its start and reason
    private Mono<Void> opened(final String member) {
        return knownNow()
            .filter(Optional::isEmpty)
            .flatMap(none -> started(member));
    }

    private Mono<Void> started(final String member) {
        return repository.insert(new Preheat(null, clock.instant(), PreheatReason.MANUAL, member))
            .doOnNext(stored -> known.set(Optional.of(stored)))
            .doOnError(failure -> forget())
            .doOnCancel(this::forget)
            .then();
    }

    private Mono<Void> ended(final PreheatEnd by) {
        return knownNow()
            .flatMap(Mono::justOrEmpty)
            .flatMap(open -> endedWith(open, by));
    }

    private Mono<Void> endedWith(final Preheat open, final PreheatEnd by) {
        return repository.end(open, clock.instant(), by)
            .doOnSuccess(stored -> endedLog(open, by))
            .doOnError(failure -> forget())
            .doOnCancel(this::forget);
    }

    private void endedLog(final Preheat open, final PreheatEnd by) {
        known.set(Optional.empty());
        log.info("The preheat of the sauna started at {} ended ({})", open.startedAt(), by.getValue());
    }

    //the read of the plug, the guard against a heater with no bound, then the end of a preheat by hand that is due; a
    //failure waits for the next pass
    private Mono<Void> check() {
        return plug.read()
            .flatMap(this::checked)
            .onErrorResume(this::checkFailed);
    }

    //the guard first, on the preheat as known before this pass: an off the end of a preheat sends in this pass is never
    //followed by a second one of the guard
    private Mono<Void> checked(final PlugReading reading) {
        return knownNow()
            .flatMap(open -> guard.check(reading, open.isPresent()))
            .then(Mono.defer(() -> due(reading)));
    }

    private Mono<Void> due(final PlugReading reading) {
        return knownNow()
            .flatMap(Mono::justOrEmpty)
            .filter(this::overdue)
            .flatMap(open -> endedInTime(reading, open));
    }

    private boolean overdue(final Preheat open) {
        return endsAt(open)
            .filter(end -> !clock.instant().isBefore(end))
            .isPresent();
    }

    //only on a plug that answered in this pass: an off sent to a plug that does not answer waits for its return. A plug
    //already off (its safety timer, the load shedding, its button) gets no command, the preheat ends all the same
    private Mono<Void> endedInTime(final PlugReading reading, final Preheat open) {
        return Mono.just(reading)
            .filter(PlugReading::reachable)
            .flatMap(answered -> offThenEnded(answered, open));
    }

    private Mono<Void> offThenEnded(final PlugReading reading, final Preheat open) {
        return offIfOn(reading)
            .then(Mono.defer(() -> endedWith(open, PreheatEnd.TIMEOUT)));
    }

    private Mono<Void> offIfOn(final PlugReading reading) {
        return Mono.just(reading)
            .filter(PlugReading::isOn)
            .flatMap(on -> plug.switchOff());
    }

    private Mono<Void> checkFailed(final Throwable failure) {
        log.warn("The pass of the preheat plug of the sauna failed: {}", failure.getMessage());
        return Mono.empty();
    }

    private Mono<Optional<Preheat>> knownNow() {
        return Mono.fromSupplier(known::get)
            .switchIfEmpty(Mono.defer(this::restore));
    }

    private Mono<Optional<Preheat>> restore() {
        return repository.open()
            .map(Optional::of)
            .defaultIfEmpty(Optional.empty())
            .doOnNext(known::set);
    }

    private void forget() {
        known.set(null);
    }

    private PreheatUnreachableException notTaken(final Throwable failure) {
        log.warn("The preheat plug of the sauna did not take the command: {}", failure.getMessage());
        return new PreheatUnreachableException();
    }

    private static boolean wanted(final String state) {
        return switch (state) {
            case "on" -> true;
            case "off" -> false;
            default -> throw new InvalidStateException();
        };
    }
}
