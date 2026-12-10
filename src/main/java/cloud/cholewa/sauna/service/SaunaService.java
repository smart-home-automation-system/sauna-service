package cloud.cholewa.sauna.service;

import cloud.cholewa.sauna.api.model.SaunaReply;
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

//What the service knows of the sauna now (HAS-592): the last reading of the cabin probe and, since HAS-593, the open
//session - both from memory, no database read. Stale after STALE_AFTER without a reading (six polls), and while there is
//none. The times are answered to the second, as the history answers its buckets
@Service
@RequiredArgsConstructor
public class SaunaService {

    static final Duration STALE_AFTER = Duration.ofMinutes(3);

    private final CabinProbe cabinProbe;
    private final SessionTracker sessionTracker;
    private final Clock clock;

    //deferred: the reading, the session and "now" are those of the request
    public Mono<SaunaReply> state() {
        return Mono.fromSupplier(this::now);
    }

    private SaunaReply now() {
        final SaunaReply.Session session = sessionTracker.open().map(this::session).orElse(null);
        return cabinProbe.last()
            .map(reading -> reply(reading, session))
            .orElseGet(() -> new SaunaReply(null, null, true, session));
    }

    private SaunaReply reply(final CabinReading reading, final SaunaReply.Session session) {
        return new SaunaReply(
            reading.celsius(),
            local(reading.at()),
            !clock.instant().isBefore(reading.at().plus(STALE_AFTER)),
            session);
    }

    private SaunaReply.Session session(final SaunaSession open) {
        return new SaunaReply.Session(
            open.isReady() ? "ready" : "heating",
            local(open.startedAt()),
            open.isReady() ? local(open.readyAt()) : null,
            open.peakTemperature());
    }

    private LocalDateTime local(final Instant at) {
        return LocalDateTime.ofInstant(at, clock.getZone()).truncatedTo(ChronoUnit.SECONDS);
    }
}
