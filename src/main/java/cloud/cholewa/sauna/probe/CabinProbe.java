package cloud.cholewa.sauna.probe;

import cloud.cholewa.commons.scheduling.ScheduledPass;
import cloud.cholewa.sauna.config.ProbeProperties;
import cloud.cholewa.sauna.history.CabinTemperatureRecorder;
import cloud.cholewa.sauna.session.SessionTracker;
import cloud.cholewa.shelly.http.ShellyGen1Client;
import cloud.cholewa.shelly.model.ExternalTemperatureValue;
import cloud.cholewa.shelly.model.Gen1DeviceStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The probe of the cabin (HAS-592): the DS18B20 of the Shelly 1 with the add-on (registry 138), a Gen1 device that can
 * only be polled. Every 30 s its {@code /status}, sensor 0 of {@code ext_temperature}: the reading of the cabin, kept
 * here for the API, handed to the history, to the rules of the sessions (HAS-593) and to the silence monitor. A failed
 * read - no answer, or an answer without a temperature in the range of a DS18B20 - keeps the last reading. One read a
 * pass, so
 * the pass is the unit the silence is judged by (HAS-109); the history, the sessions and the notice never fail it, and
 * the whole pass is bounded at {@link #LIMIT}, below the delay.
 */
@Component
@RequiredArgsConstructor
public class CabinProbe {

    //a read (connect 3 s and answer 5 s at most - shelly.client), the store and the sessions side by side (5 s each)
    //with the notices of the sessions after them (6 s, HAS-594), and a notice of the silence (10 s) - below the delay
    //of 30 s
    static final Duration LIMIT = Duration.ofSeconds(29);

    private static final String FIRST_SENSOR = "0";
    //what a DS18B20 measures; a value outside is a sensor that came loose, never the cabin
    private static final BigDecimal LOWEST = new BigDecimal("-55");
    private static final BigDecimal HIGHEST = new BigDecimal("125");

    private final ShellyGen1Client shellyGen1Client;
    private final ProbeProperties properties;
    private final CabinTemperatureRecorder recorder;
    private final SessionTracker sessions;
    private final ProbeSilenceMonitor monitor;
    private final Clock clock;

    //the last reading of the cabin; empty until the first read of the pod
    private final AtomicReference<CabinReading> last = new AtomicReference<>();

    @Scheduled(initialDelayString = "PT10S", fixedDelayString = "PT30S")
    Mono<Void> poll() {
        return ScheduledPass.bounded("cabin probe", LIMIT, this::pass);
    }

    //the last reading the probe gave, however old - empty while this pod has not read it yet
    public Optional<CabinReading> last() {
        return Optional.ofNullable(last.get());
    }

    Mono<Void> pass() {
        return read()
            .flatMap(this::accepted)
            .onErrorResume(this::failed)
            .then(monitor.report());
    }

    private Mono<CabinReading> read() {
        return shellyGen1Client.status(properties.address())
            .flatMap(this::reading);
    }

    private Mono<CabinReading> reading(final Gen1DeviceStatus status) {
        return Mono.justOrEmpty(temperature(status))
            .switchIfEmpty(Mono.error(() -> new ProbeReadException("no temperature of its add-on")))
            .filter(CabinProbe::measurable)
            .switchIfEmpty(Mono.error(() -> new ProbeReadException("a temperature outside the range of a DS18B20")))
            .map(celsius -> new CabinReading(celsius, clock.instant()));
    }

    private Mono<Void> accepted(final CabinReading reading) {
        last.set(reading);
        monitor.answered(reading.at());
        return Mono.when(recorder.store(reading), sessions.observe(reading));
    }

    private Mono<Void> failed(final Throwable failure) {
        monitor.failed(clock.instant(), failure);
        return Mono.empty();
    }

    private static Optional<BigDecimal> temperature(final Gen1DeviceStatus status) {
        return Optional.ofNullable(status.getExtTemperature())
            .map(sensors -> sensors.get(FIRST_SENSOR))
            .map(ExternalTemperatureValue::gettC)
            .map(celsius -> BigDecimal.valueOf(celsius).setScale(2, RoundingMode.HALF_UP));
    }

    private static boolean measurable(final BigDecimal celsius) {
        return celsius.compareTo(LOWEST) >= 0 && celsius.compareTo(HIGHEST) <= 0;
    }
}
