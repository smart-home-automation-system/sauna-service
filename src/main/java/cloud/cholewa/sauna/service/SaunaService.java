package cloud.cholewa.sauna.service;

import cloud.cholewa.sauna.api.model.SaunaReply;
import cloud.cholewa.sauna.door.DoorReport;
import cloud.cholewa.sauna.door.DoorSensor;
import cloud.cholewa.sauna.preheat.AutomationSwitch;
import cloud.cholewa.sauna.preheat.PlugReading;
import cloud.cholewa.sauna.preheat.Preheat;
import cloud.cholewa.sauna.preheat.PreheatControl;
import cloud.cholewa.sauna.preheat.PreheatPlug;
import cloud.cholewa.sauna.probe.CabinProbe;
import cloud.cholewa.sauna.probe.CabinReading;
import cloud.cholewa.sauna.session.SaunaSession;
import cloud.cholewa.sauna.session.SessionTracker;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

//What the service knows of the sauna now (HAS-592): the last reading of the cabin probe, since HAS-593 the open session
//and since HAS-595 the preheat plug - all from memory, no database read. The cabin is stale after STALE_AFTER without a
//reading (six polls), and while there is none; the plug is not reachable after PLUG_STALE_AFTER without an answer (four
//polls). The times are answered to the second, as the history answers its buckets. Since HAS-596 the switch of the
//automation of the preheat, read and set; since HAS-605 the entrance door as it last reported, its last report read
//back from the database once after a start
@Service
@RequiredArgsConstructor
public class SaunaService {

    static final Duration STALE_AFTER = Duration.ofMinutes(3);
    static final Duration PLUG_STALE_AFTER = Duration.ofMinutes(2);

    private final CabinProbe cabinProbe;
    private final SessionTracker sessionTracker;
    private final PreheatPlug preheatPlug;
    private final PreheatControl preheatControl;
    private final AutomationSwitch automationSwitch;
    private final DoorSensor doorSensor;
    private final Clock clock;

    //deferred: the reading, the session, the plug, the door and "now" are those of the request
    public Mono<SaunaReply> state() {
        return doorSensor.readBack()
            .then(Mono.fromSupplier(this::now));
    }

    //the switch of the automation of the preheat set (HAS-596): 400 INVALID_AUTOMATION without the value; answers it as
    //it stands after the store
    public Mono<SaunaReply.Automation> automation(final Boolean enabled) {
        return automationSwitch.set(enabled)
            .map(this::automationReply);
    }

    private SaunaReply.Automation automationReply(final Boolean enabled) {
        return new SaunaReply.Automation(enabled, automationSwitch.automatic());
    }

    private SaunaReply now() {
        final SaunaReply.Session session = sessionTracker.open().map(this::session).orElse(null);
        final SaunaReply.Preheat preheat = preheat();
        final SaunaReply.Door door = doorSensor.last().map(this::door).orElse(null);
        return cabinProbe.last()
            .map(reading -> reply(reading, session, preheat, door))
            .orElseGet(() -> new SaunaReply(null, null, true, session, preheat, door));
    }

    private SaunaReply reply(final CabinReading reading, final SaunaReply.Session session,
                             final SaunaReply.Preheat preheat, final SaunaReply.Door door) {
        return new SaunaReply(
            reading.celsius(),
            local(reading.at()),
            !clock.instant().isBefore(reading.at().plus(STALE_AFTER)),
            session,
            preheat,
            door);
    }

    private SaunaReply.Door door(final DoorReport report) {
        return new SaunaReply.Door(report.state().getValue(), local(report.at()));
    }

    private SaunaReply.Session session(final SaunaSession open) {
        return new SaunaReply.Session(
            open.isReady() ? "ready" : "heating",
            local(open.startedAt()),
            open.isReady() ? local(open.readyAt()) : null,
            open.peakTemperature());
    }

    private SaunaReply.Preheat preheat() {
        final Optional<PlugReading> plug = preheatPlug.last()
            .filter(PlugReading::reachable)
            .filter(reading -> clock.instant().isBefore(reading.at().plus(PLUG_STALE_AFTER)));
        final Optional<Preheat> open = preheatControl.open();
        return new SaunaReply.Preheat(
            plug.isPresent(),
            plug.map(PlugReading::on).orElse(null),
            plug.map(PlugReading::power).orElse(null),
            plug.map(PlugReading::safetyOffAt).map(this::local).orElse(null),
            open.map(Preheat::startedAt).map(this::local).orElse(null),
            open.map(preheat -> preheat.reason().getValue()).orElse(null),
            open.flatMap(preheatControl::endsAt).map(this::local).orElse(null),
            automationReply(automationSwitch.known().orElse(null)));
    }

    private LocalDateTime local(final Instant at) {
        return LocalDateTime.ofInstant(at, clock.getZone()).truncatedTo(ChronoUnit.SECONDS);
    }
}
