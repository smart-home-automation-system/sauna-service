package cloud.cholewa.sauna.lights;

import cloud.cholewa.commons.scheduling.ScheduledPass;
import cloud.cholewa.sauna.config.LightsProperties;
import cloud.cholewa.sauna.lights.LightMemory.Sent;
import cloud.cholewa.sauna.probe.CabinReading;
import cloud.cholewa.sauna.session.KnownSessions;
import cloud.cholewa.sauna.session.SerialLane;
import cloud.cholewa.sauna.session.SessionTracker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.context.ContextView;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The lights of the sauna following the cabin (HAS-606): every reading of the probe (every 5 s) at once, and every 30 s
 * whatever the probe says, the open session through {@link LightRules}; at every opening of the entrance door the light
 * at the door. While a session is open the lights are read from light-service when a command is due, and at least every
 * {@link #READ_EVERY} - a pass every 5 s would otherwise read both lights every 5 s. The commands go to
 * light-service under the source {@code sauna}, one after the other, each sent once - a colour refused is sent again by
 * the next pass, an off is not (the auto_off of the controller ends the light within 30 min anyway). The pass and the
 * door run one at a time through a {@link SerialLane}; what the lights know is in memory ({@link LightMemory}).
 * <p>
 * While {@code sauna.lights.automatic} is false the decisions are logged and nothing is sent - a colour then counts as
 * taken, so the log shows what would be sent and when.
 */
@Slf4j
@Service
public class SaunaLights {

    //two reads of light-service (answered from its memory) and two commands, each waiting for the RGBW2 (up to 8 s behind
    //light-service) - below the delay of 30 s; a pass cut off by a hung light-service leaves its colours unsent, sent
    //again by the next pass
    static final Duration LIMIT = Duration.ofSeconds(29);
    //the door waits for a pass in the lane before it at most, then its own reads and commands
    static final Duration DOOR_LIMIT = LIMIT.plus(LIMIT);
    //while a session is open and nothing is due, the lights are read this often - a light switched off by somebody, or
    //on again, is seen within it
    static final Duration READ_EVERY = Duration.ofSeconds(30);

    private final LightRules rules;
    private final LightClient client;
    private final SessionTracker sessions;
    private final LightsProperties properties;
    private final Clock clock;

    private final SerialLane lane = new SerialLane();
    private final AtomicReference<LightMemory> memory = new AtomicReference<>(LightMemory.initial());
    //the lights as last read, and when; read again when a command is due or READ_EVERY passed
    private final AtomicReference<Map<Long, LightReading>> lightsSeen = new AtomicReference<>(Map.of());
    private final AtomicReference<Instant> lightsReadAt = new AtomicReference<>();
    //the pass for a reading waiting in the lane, null while none waits; the readings meanwhile need no pass of their own
    //- it takes the newest. Its own token, so the end of a pass never clears the token of the next one
    private final AtomicReference<Object> waitingPass = new AtomicReference<>();

    public SaunaLights(
        final LightRules rules,
        final LightClient client,
        final SessionTracker sessions,
        final LightsProperties properties,
        final Clock clock
    ) {
        this.rules = rules;
        this.client = client;
        this.sessions = sessions;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(initialDelayString = "PT20S", fixedDelayString = "PT30S")
    Mono<Void> poll() {
        return ScheduledPass.bounded("sauna lights", LIMIT, this::pass);
    }

    //a reading of the probe: counted at once, and a pass for it run on its own - the pass of the probe never waits for
    //light-service; while one waits for the lane, a newer reading rides with it
    public Mono<Void> observe(final CabinReading reading) {
        return Mono.deferContextual(context -> Mono.fromRunnable(() -> followTheReading(reading, context)));
    }

    //the entrance door opened: completes at once and lights the door on its own, so the call of the sensor never waits
    //for light-service; the trace of the report goes on
    public Mono<Void> doorOpened() {
        return Mono.deferContextual(context -> Mono.fromRunnable(() -> lightTheDoor(context)));
    }

    void counted(final CabinReading reading) {
        memory.updateAndGet(known -> rules.read(known, reading));
    }

    Mono<Void> pass() {
        return lane.run(this::follow);
    }

    Mono<Void> door() {
        return lane.run(this::forTheDoor);
    }

    private void followTheReading(final CabinReading reading, final ContextView context) {
        counted(reading);
        final Object token = new Object();
        if (!waitingPass.compareAndSet(null, token)) {
            return;
        }
        lane.run(() -> followTheNewest(token))
            .timeout(LIMIT)
            .doFinally(signal -> waitingPass.compareAndSet(token, null))
            .onErrorResume(this::passFailed)
            .contextWrite(context)
            .subscribe();
    }

    //no longer waiting: a reading that comes while this pass runs gets a pass of its own
    private Mono<Void> followTheNewest(final Object token) {
        waitingPass.compareAndSet(token, null);
        return follow();
    }

    private void lightTheDoor(final ContextView context) {
        door()
            .timeout(DOOR_LIMIT)
            .onErrorResume(this::doorFailed)
            .contextWrite(context)
            .subscribe();
    }

    //the decision on the lights as last read; while a session is open the lights are read again first when that decision
    //sends anything or they were read READ_EVERY ago, and the decision taken anew - on the session as it stood at the
    //start of the pass, read once
    private Mono<Void> follow() {
        final LightSituation seen = situation(lightsSeen.get());
        final LightDecision decision = rules.pass(memory.get(), seen);
        return Mono.just(seen)
            .filter(situation -> situation.session() != null && readDue(decision, situation.at()))
            .flatMap(this::readAgain)
            .map(situation -> rules.pass(memory.get(), situation))
            .defaultIfEmpty(decision)
            .flatMap(this::acted)
            .onErrorResume(this::passFailed);
    }

    private boolean readDue(final LightDecision decision, final Instant now) {
        final Instant readAt = lightsReadAt.get();
        return !decision.commands().isEmpty() || readAt == null || !now.isBefore(readAt.plus(READ_EVERY));
    }

    private Mono<LightSituation> readAgain(final LightSituation seen) {
        return readLights()
            .doOnNext(this::seenNow)
            .map(seen::withLights);
    }

    private void seenNow(final Map<Long, LightReading> lights) {
        lightsSeen.set(lights);
        lightsReadAt.set(clock.instant());
    }

    private Mono<Void> forTheDoor() {
        final LightSituation seen = situation(Map.of());
        return readAgain(seen)
            .map(situation -> rules.door(memory.get(), situation))
            .flatMap(this::acted);
    }

    //both lights, one after the other; a read never fails
    private Mono<Map<Long, LightReading>> readLights() {
        return Flux.fromIterable(rules.lights())
            .concatMap(this::readLight)
            .collectMap(Map.Entry::getKey, Map.Entry::getValue);
    }

    private Mono<Map.Entry<Long, LightReading>> readLight(final long light) {
        return client.read(light)
            .map(reading -> Map.entry(light, reading));
    }

    //the sessions read once: two reads could straddle a failed write of the tracker and switch the lights off mid-session
    private LightSituation situation(final Map<Long, LightReading> lights) {
        final KnownSessions known = sessions.sessions();
        return new LightSituation(known.known(), known.open(), known.ended(), lights, clock.instant());
    }

    private Mono<Void> acted(final LightDecision decision) {
        heldNews(memory.get(), decision.next());
        memory.set(decision.next());
        return Flux.fromIterable(decision.commands())
            .concatMap(this::sent)
            .then();
    }

    private Mono<Void> sent(final LightCommand command) {
        return properties.automatic() ? sentToLightService(command) : logged(command);
    }

    private Mono<Void> sentToLightService(final LightCommand command) {
        return client.send(command)
            .then(Mono.fromRunnable(() -> taken(command, "")))
            .onErrorResume(failure -> notTaken(command, failure))
            .then();
    }

    private Mono<Void> logged(final LightCommand command) {
        return Mono.fromRunnable(() -> taken(command, " - sauna.lights.automatic is false, nothing sent"));
    }

    private void taken(final LightCommand command, final String nothingSent) {
        if (command.switchesOff()) {
            log.info("The light {} of the sauna switched off at the end of the session{}", command.light(), nothingSent);
            return;
        }
        memory.updateAndGet(known -> known.sentTo(command.light(), new Sent(clock.instant(), command.band())));
        log.info("The light {} of the sauna set to {} at brightness {} ({}, {}){}", command.light(),
            command.color().rgbText(), command.color().brightness(), bandText(command.band()),
            command.reason().name().toLowerCase(Locale.ROOT), nothingSent);
    }

    private Mono<Void> notTaken(final LightCommand command, final Throwable failure) {
        log.warn("light-service did not take the {} of the light {} of the sauna{}: {}",
            command.switchesOff() ? "off" : "colour", command.light(),
            command.switchesOff() ? "" : ", sent again with the next pass", failure.getMessage());
        return Mono.empty();
    }

    //a light newly held off by somebody, at INFO
    private static void heldNews(final LightMemory before, final LightMemory after) {
        after.held().stream()
            .filter(light -> !before.held().contains(light))
            .forEach(light -> log.info("The light {} of the sauna was switched off by somebody, left off until the "
                + "entrance door opens", light));
    }

    private String bandText(final int band) {
        return band == LightRules.WHITE
            ? "white, the cabin below " + properties.whiteBelow() + " C"
            : "hue " + band + " of " + rules.last() + ", the cabin from "
                + properties.whiteBelow().add(properties.step().multiply(BigDecimal.valueOf(band))) + " C";
    }

    private Mono<Void> passFailed(final Throwable failure) {
        log.warn("The pass of the lights of the sauna failed: {}", failure.getMessage());
        return Mono.empty();
    }

    private Mono<Void> doorFailed(final Throwable failure) {
        log.warn("The lights of the sauna were not lit for the entrance door: {}", failure.getMessage());
        return Mono.empty();
    }

    //what the lights know now, for the tests
    LightMemory known() {
        return memory.get();
    }
}
