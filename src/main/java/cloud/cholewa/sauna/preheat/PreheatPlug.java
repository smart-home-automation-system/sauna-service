package cloud.cholewa.sauna.preheat;

import cloud.cholewa.sauna.config.PreheatProperties;
import cloud.cholewa.shelly.http.ShellyRpcClient;
import cloud.cholewa.shelly.model.SwitchStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The preheat plug of the vestibule (HAS-595): the Plus Plug S SAUNA PREHEAT, output 0, over the RPC of its firmware. The
 * last read is kept here for the API. A command is sent once and never repeated (a timeout may mean it was carried out -
 * the next read says); every on carries the safety timer {@code sauna.preheat.safety-off} as {@code toggle_after}, so
 * the plug switches itself off even with the service gone. The device-wide {@code auto_off} is not used: it would cut
 * whatever else the plug feeds (the camera today).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PreheatPlug {

    static final int OUTPUT = 0;

    private final ShellyRpcClient shellyRpcClient;
    private final PreheatProperties properties;
    private final Clock clock;

    //the last read of the plug; empty until the first read of the pod
    private final AtomicReference<PlugReading> last = new AtomicReference<>();

    //the last read the plug gave, however old - empty while this pod has not read it yet
    public Optional<PlugReading> last() {
        return Optional.ofNullable(last.get());
    }

    //never fails: a plug that does not answer is a reading of its own
    Mono<PlugReading> read() {
        return shellyRpcClient.switchStatus(properties.address(), OUTPUT)
            .map(this::reading)
            .onErrorResume(this::unreachable)
            .doOnNext(this::keep);
    }

    Mono<Void> switchOn() {
        return shellyRpcClient.switchSet(properties.address(), OUTPUT, true, safetySeconds());
    }

    Mono<Void> switchOff() {
        return shellyRpcClient.switchSet(properties.address(), OUTPUT, false);
    }

    int safetySeconds() {
        return Math.toIntExact(properties.safetyOff().toSeconds());
    }

    private PlugReading reading(final SwitchStatus status) {
        return new PlugReading(true, status.getOutput(), power(status), safetyOffAt(status), clock.instant());
    }

    private Mono<PlugReading> unreachable(final Throwable failure) {
        return Mono.fromSupplier(() -> notAnswered(failure));
    }

    private PlugReading notAnswered(final Throwable failure) {
        final boolean wasReachable = last().map(PlugReading::reachable).orElse(true);
        if (wasReachable) {
            log.warn("The preheat plug of the sauna does not answer: {}", failure.getMessage());
        }
        return PlugReading.unreachable(clock.instant());
    }

    private void keep(final PlugReading reading) {
        final boolean wasReachable = last().map(PlugReading::reachable).orElse(true);
        if (reading.reachable() && !wasReachable) {
            log.info("The preheat plug of the sauna answers again");
        }
        last.set(reading);
    }

    private static BigDecimal power(final SwitchStatus status) {
        return Optional.ofNullable(status.getApower())
            .map(watts -> BigDecimal.valueOf(watts).setScale(1, RoundingMode.HALF_UP))
            .orElse(null);
    }

    //Unix seconds with a fraction; both fields come only while a timer runs
    private static Instant safetyOffAt(final SwitchStatus status) {
        if (status.getTimerStartedAt() == null || status.getTimerDuration() == null) {
            return null;
        }
        return Instant.ofEpochMilli(Math.round((status.getTimerStartedAt() + status.getTimerDuration()) * 1000));
    }
}
