package cloud.cholewa.sauna.vestibule;

import cloud.cholewa.commons.scheduling.ScheduledPass;
import cloud.cholewa.sauna.config.VestibuleProperties;
import cloud.cholewa.sauna.history.TemperatureRecorder;
import cloud.cholewa.sauna.history.TemperatureSeries;
import cloud.cholewa.shelly.http.ShellyRpcClient;
import cloud.cholewa.shelly.model.ShellyComponent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The thermometer of the vestibule (HAS-603): a BLU H&T, heard by a BTHome gateway (SANCTUM BOOK), which holds the last
 * value of each object of the sensor with the time it heard it. Every minute the dynamic components of the gateway
 * ({@code Shelly.GetComponents}): the {@code bthomesensor} of the address of the sensor with the temperature object
 * (0x45) is the reading - found by the address and the object, never by its component id, which a new add would
 * change. The sensor sends a packet about once a minute and the gateway stamps each one, so a read brings a newer
 * reading even when the temperature did not change; a reading not newer than the last one is not taken again.
 * <p>
 * A taken reading is kept here for the API and handed to the history ({@link TemperatureRecorder}, the rules of the
 * cabin). A failed read - no answer, or a gateway that holds no temperature of the sensor - keeps the last reading; the
 * first failure is a WARN, the return an INFO. No alert of a silence: the reading is information, nothing acts on it
 * (the preheat has the thermostat of its heater). The pass is bounded at {@link #LIMIT}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VestibuleThermometer {

    //the pages of the components (a page of about ten - two reads for the gateway of today, connect 3 s and answer 5 s
    //at most each - shelly.client) and the store (5 s); below the delay of a minute
    static final Duration LIMIT = Duration.ofSeconds(30);
    //the BTHome object of a temperature in C
    static final int TEMPERATURE_OBJECT = 0x45;

    private static final String SENSOR = "bthomesensor:";
    //the range of the cabin, which the table keeps too; an H&T measures far less, so a value outside is no reading
    private static final BigDecimal LOWEST = new BigDecimal("-55");
    private static final BigDecimal HIGHEST = new BigDecimal("125");

    private final ShellyRpcClient shellyRpcClient;
    private final VestibuleProperties properties;
    private final TemperatureRecorder recorder;
    private final Clock clock;

    //the last reading of the vestibule; empty until the first read of the pod
    private final AtomicReference<VestibuleReading> last = new AtomicReference<>();
    //the time the gateway stamped on the last packet taken, as it gave it - what is newer is judged by it, never by the
    //time capped at now (a gateway clock ahead would make the same packet look newer at every read)
    private final AtomicReference<Instant> lastHeard = new AtomicReference<>();
    //the last read failed - the first failure is a WARN, its end an INFO
    private final AtomicBoolean failing = new AtomicBoolean();

    @Scheduled(initialDelayString = "PT15S", fixedDelayString = "PT60S")
    Mono<Void> poll() {
        return ScheduledPass.bounded("vestibule thermometer", LIMIT, this::pass);
    }

    //the last reading the gateway gave, however old - empty while this pod has not read it yet
    public Optional<VestibuleReading> last() {
        return Optional.ofNullable(last.get());
    }

    Mono<Void> pass() {
        return shellyRpcClient.dynamicComponents(properties.gateway())
            .flatMap(this::reading)
            .flatMap(this::accepted)
            .onErrorResume(this::failed);
    }

    private Mono<Heard> reading(final List<ShellyComponent> components) {
        return Mono.justOrEmpty(temperature(components, properties.sensor()))
            .switchIfEmpty(Mono.error(() -> new VestibuleReadException("no temperature of the sensor on the gateway")));
    }

    private Mono<Void> accepted(final Heard reading) {
        if (failing.compareAndSet(true, false)) {
            log.info("The thermometer of the vestibule is read again");
        }
        return Mono.just(reading)
            .filter(this::newer)
            .flatMap(this::taken);
    }

    private boolean newer(final Heard reading) {
        final Instant before = lastHeard.get();
        return before == null || reading.heard().isAfter(before);
    }

    //the time kept and stored is never later than now
    private Mono<Void> taken(final Heard heard) {
        final Instant now = clock.instant();
        final VestibuleReading reading =
            new VestibuleReading(heard.celsius(), heard.heard().isAfter(now) ? now : heard.heard());
        lastHeard.set(heard.heard());
        last.set(reading);
        return recorder.store(TemperatureSeries.VESTIBULE, reading.celsius(), reading.at());
    }

    private Mono<Void> failed(final Throwable failure) {
        if (failing.compareAndSet(false, true)) {
            log.warn("The thermometer of the vestibule could not be read from its gateway, the last reading holds: {}",
                failure.toString());
        } else {
            log.debug("The thermometer of the vestibule could not be read again: {}", failure.toString());
        }
        return Mono.empty();
    }

    /** A temperature of the sensor with the time the gateway stamped on its packet, as the gateway gave it. */
    record Heard(BigDecimal celsius, Instant heard) {
    }

    //the temperature component of the sensor among the components of the gateway, with the time it was heard
    static Optional<Heard> temperature(final List<ShellyComponent> components, final String sensor) {
        return components.stream()
            .filter(component -> component.getKey() != null && component.getKey().startsWith(SENSOR))
            .filter(component -> isTemperatureOf(component.getConfig(), sensor))
            .findFirst()
            .flatMap(component -> heard(component.getStatus()));
    }

    private static boolean isTemperatureOf(final Map<String, Object> config, final String sensor) {
        return config != null
            && config.get("addr") instanceof String address && address.equalsIgnoreCase(sensor)
            && config.get("obj_id") instanceof Number object && object.intValue() == TEMPERATURE_OBJECT;
    }

    //a value that is not a number, or no time it was heard, is no reading: a sensor not heard since the gateway started
    //holds null
    private static Optional<Heard> heard(final Map<String, Object> status) {
        if (status == null
            || !(status.get("value") instanceof Number value)
            || !(status.get("last_updated_ts") instanceof Number heard)
            || heard.longValue() <= 0) {
            return Optional.empty();
        }
        final BigDecimal celsius = BigDecimal.valueOf(value.doubleValue()).setScale(2, RoundingMode.HALF_UP);
        if (celsius.compareTo(LOWEST) < 0 || celsius.compareTo(HIGHEST) > 0) {
            return Optional.empty();
        }
        return Optional.of(new Heard(celsius, Instant.ofEpochSecond(heard.longValue())));
    }
}
