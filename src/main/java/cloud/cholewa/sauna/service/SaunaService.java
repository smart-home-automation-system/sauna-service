package cloud.cholewa.sauna.service;

import cloud.cholewa.sauna.api.model.SaunaReply;
import cloud.cholewa.sauna.probe.CabinProbe;
import cloud.cholewa.sauna.probe.CabinReading;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

//What the service knows of the sauna now (HAS-592): the last reading of the cabin probe, from memory - no database
//read. Stale after STALE_AFTER without a reading (six polls), and while there is none. The time is answered to the
//second, as the history answers its buckets
@Service
@RequiredArgsConstructor
public class SaunaService {

    static final Duration STALE_AFTER = Duration.ofMinutes(3);

    private final CabinProbe cabinProbe;
    private final Clock clock;

    //deferred: the reading and "now" are those of the request
    public Mono<SaunaReply> state() {
        return Mono.fromSupplier(() -> cabinProbe.last()
            .map(this::reply)
            .orElseGet(() -> new SaunaReply(null, null, true)));
    }

    private SaunaReply reply(final CabinReading reading) {
        return new SaunaReply(
            reading.celsius(),
            LocalDateTime.ofInstant(reading.at(), clock.getZone()).truncatedTo(ChronoUnit.SECONDS),
            !clock.instant().isBefore(reading.at().plus(STALE_AFTER)));
    }
}
