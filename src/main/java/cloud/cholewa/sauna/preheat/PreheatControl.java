package cloud.cholewa.sauna.preheat;

import cloud.cholewa.commons.scheduling.ScheduledPass;
import cloud.cholewa.sauna.config.PreheatProperties;
import cloud.cholewa.sauna.energy.EnergyClient;
import cloud.cholewa.sauna.error.InvalidStateException;
import cloud.cholewa.sauna.error.PreheatUnreachableException;
import cloud.cholewa.sauna.registry.HouseholdMembers;
import cloud.cholewa.sauna.session.SerialLane;
import cloud.cholewa.sauna.session.SessionTracker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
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
 * <p>
 * The automation (HAS-596): in every pass, after the guard and before the end in time, {@link PreheatRules} decides from
 * the open session, the open preheat and the read of the plug - on at the start of a session with a preheat of the
 * session, the safety timer renewed while it lasts, off at its end. The load shedding of energy-service is read only when
 * an on is due. While {@code sauna.preheat.automatic} is false the decision is logged and nothing is sent nor stored.
 */
@Slf4j
@Service
public class PreheatControl {

    //a read, the off of the guard and a command of the automation (connect 3 s and answer 5 s each at most -
    //shelly.client), a few statements and, when the automation is about to switch on, the read of energy-service (3 s and
    //3 s) - below the delay of 30 s (25 s before HAS-596)
    static final Duration LIMIT = Duration.ofSeconds(29);

    private final PreheatPlug plug;
    private final PreheatRepository repository;
    private final PreheatProperties properties;
    private final SessionTracker sessions;
    private final HouseholdMembers members;
    private final PreheatGuard guard;
    private final PreheatRules rules;
    private final AutomationSwitch automationSwitch;
    private final EnergyClient energy;
    private final Clock clock;

    private final SerialLane lane = new SerialLane();

    //the open preheat as last stored: empty when none is open, null while it is not known (before the first read of
    //the database, after a failed write)
    private final AtomicReference<Optional<Preheat>> known = new AtomicReference<>();

    //what the automation knows between two passes (HAS-596), from the start of this pod
    private final AtomicReference<Automation> automation;

    @SuppressWarnings("java:S107") //the collaborators of the preheat, each a part of its own
    public PreheatControl(
        final PreheatPlug plug,
        final PreheatRepository repository,
        final PreheatProperties properties,
        final SessionTracker sessions,
        final HouseholdMembers members,
        final PreheatGuard guard,
        final PreheatRules rules,
        final AutomationSwitch automationSwitch,
        final EnergyClient energy,
        final Clock clock
    ) {
        this.plug = plug;
        this.repository = repository;
        this.properties = properties;
        this.sessions = sessions;
        this.members = members;
        this.guard = guard;
        this.rules = rules;
        this.automationSwitch = automationSwitch;
        this.energy = energy;
        this.clock = clock;
        this.automation = new AtomicReference<>(Automation.at(clock.instant()));
    }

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
            .then(Mono.fromRunnable(this::byHand))
            .then(Mono.defer(() -> opened(member)));
    }

    private Mono<Void> switchedOff(final String member) {
        return plug.switchOff()
            .onErrorMap(this::notTaken)
            .then(Mono.fromRunnable(() -> log.info("The preheat of the sauna switched off by {}", member)))
            .then(Mono.fromRunnable(this::byHand))
            .then(Mono.defer(() -> ended(PreheatEnd.MANUAL)));
    }

    //an on while a preheat is open only re-armed the timer of the plug: the open one keeps its start and reason
    private Mono<Void> opened(final String member) {
        return knownNow()
            .filter(Optional::isEmpty)
            .flatMap(none -> started(new Preheat(null, clock.instant(), PreheatReason.MANUAL, member)));
    }

    //a command by hand overrides one of the automation still waiting for its confirmation: never sent again over it
    private void byHand() {
        automation.updateAndGet(Automation::unsent);
    }

    private Mono<Void> started(final Preheat preheat) {
        return repository.insert(preheat)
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
            .then(Mono.defer(() -> automated(reading)))
            .then(Mono.defer(() -> due(reading)));
    }

    private Mono<Void> due(final PlugReading reading) {
        return knownNow()
            .flatMap(Mono::justOrEmpty)
            .filter(this::overdue)
            .flatMap(open -> endedInTime(reading, open));
    }

    //only while the sessions are known: right after a start an open session is not known yet
    private boolean overdue(final Preheat open) {
        return sessions.isKnown() && endsAt(open)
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

    //HAS-596: what the rules decide for this pass, done - or only logged while sauna.preheat.automatic is false. The
    //switch is read first (GET /home/sauna shows it from the first pass on); waits while the sessions are not known;
    //never fails the pass
    private Mono<Void> automated(final PlugReading reading) {
        return automationSwitch.enabled()
            .filter(enabled -> sessions.isKnown())
            .flatMap(enabled -> situation(reading, enabled))
            .flatMap(this::decision)
            .flatMap(this::acted)
            .onErrorResume(this::notAutomated);
    }

    private Mono<Situation> situation(final PlugReading reading, final boolean enabled) {
        return knownNow()
            .map(open -> new Situation(true, sessions.open().orElse(null), open.orElse(null), reading, null, enabled,
                clock.instant()));
    }

    //the load shedding is read only when an on is due
    private Mono<Decision> decision(final Situation situation) {
        return Mono.just(rules.decide(automation.get(), situation))
            .filter(first -> first.action() != Action.READ_ENERGY)
            .switchIfEmpty(Mono.defer(() -> withShedding(situation)));
    }

    private Mono<Decision> withShedding(final Situation situation) {
        return energy.shedding()
            .map(shedding -> rules.decide(automation.get(), situation.withShedding(shedding)));
    }

    //the next state is kept whether the command is taken or not: one the plug does not show is sent again by the rules
    private Mono<Void> acted(final Decision decision) {
        final Automation before = automation.get();
        told(before, decision);
        return properties.automatic() ? sent(decision) : logged(decision);
    }

    //nothing sent; a preheat of a session an earlier pod opened (automatic true then) still ends with its session in the
    //table, or it would never end and would keep the guard off
    private Mono<Void> logged(final Decision decision) {
        automation.set(decision.next().unsent());
        return Mono.just(decision.action())
            .filter(action -> action == Action.END || action == Action.CLOSE)
            .flatMap(ending -> knownNow())
            .flatMap(Mono::justOrEmpty)
            .filter(open -> open.reason() == PreheatReason.SESSION)
            .flatMap(open -> endedWith(open, PreheatEnd.SESSION));
    }

    private Mono<Void> sent(final Decision decision) {
        automation.set(decision.next());
        return switch (decision.action()) {
            case START, RESEND_ON -> onForTheSession();
            case RENEW -> automaticCommand(plug.switchOn());
            case END, RESEND_OFF -> offForTheEnd();
            case CLOSE -> ended(PreheatEnd.SESSION);
            default -> Mono.empty();
        };
    }

    //the on, then a preheat of the session unless one is open (a preheat by hand keeps its reason)
    private Mono<Void> onForTheSession() {
        return automaticCommand(plug.switchOn()
            .then(Mono.defer(this::openedForTheSession)));
    }

    private Mono<Void> openedForTheSession() {
        return knownNow()
            .filter(Optional::isEmpty)
            .flatMap(none -> started(new Preheat(null, clock.instant(), PreheatReason.SESSION, null)));
    }

    //the off, then the open preheat ended with its session - by hand or of the session alike
    private Mono<Void> offForTheEnd() {
        return automaticCommand(plug.switchOff()
            .then(Mono.defer(() -> ended(PreheatEnd.SESSION))));
    }

    //sent once; a failure is logged and the rules send it again once the plug does not show it
    private Mono<Void> automaticCommand(final Mono<Void> command) {
        return command.onErrorResume(this::automaticNotTaken);
    }

    private Mono<Void> automaticNotTaken(final Throwable failure) {
        log.warn("A command of the automation of the preheat of the sauna was not taken: {}", failure.getMessage());
        return Mono.empty();
    }

    private Mono<Void> notAutomated(final Throwable failure) {
        log.warn("The automation of the preheat of the sauna skipped this pass: {}", failure.getMessage());
        return Mono.empty();
    }

    //what the automation does, at INFO - only what changes; a renewal while nothing is sent repeats every pass, so DEBUG
    private void told(final Automation before, final Decision decision) {
        final String nothingSent = properties.automatic() ? "" : " - sauna.preheat.automatic is false, nothing sent";
        final Automation next = decision.next();
        if (next.held() && !before.held()) {
            log.info("The preheat of the sauna is not switched on for the session: the load shedding of energy-service is "
                + "on or not known");
        }
        switch (decision.action()) {
            case START -> log.info("The preheat of the sauna switched on for the session started at {}{}",
                next.episode(), nothingSent);
            case RENEW -> logRenewal(nothingSent);
            case RESEND_ON, RESEND_OFF -> log.warn("The preheat plug of the sauna did not show the {} of the automation "
                + "after {}, sent again", decision.action() == Action.RESEND_ON ? "on" : "off", PreheatRules.CONFIRM_AFTER);
            case END -> log.info("The preheat of the sauna switched off at the end of the session{}", nothingSent);
            case CLOSE -> log.info("The preheat of the sauna ended with the session, the plug already off{}",
                nothingSent);
            case GIVE_UP -> log.warn("The preheat plug of the sauna never showed the {} of the automation, not sent again",
                before.pending().action().name().toLowerCase(Locale.ROOT));
            default -> log.trace("Nothing for the automation of the preheat of the sauna in this pass");
        }
    }

    private void logRenewal(final String nothingSent) {
        if (properties.automatic()) {
            log.info("The safety timer of the preheat plug of the sauna renewed for the session");
        } else {
            log.debug("The safety timer of the preheat plug of the sauna would be renewed for the session{}",
                nothingSent);
        }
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
