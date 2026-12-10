package cloud.cholewa.sauna.preheat;

import cloud.cholewa.commons.notification.NotificationPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The guard of the preheat plug (HAS-595, owner 2026-12-10): the fan heater never runs without a bound. A plug that reads
 * on, draws more than {@link #HEATER_ABOVE} and runs no timer while the service holds no preheat was switched on by
 * someone else - the load shedding of energy-service after an outage (a {@code Switch.Set} without a timer), the button
 * of the plug, the Shelly app. It is switched off once and the technical channel is told; an off that fails is told and
 * not repeated - the next episode starts once the plug is seen out of that state. The camera the plug feeds today draws
 * a few watts and is never cut by it.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PreheatGuard {

    //the camera draws 3-4 W, the fan heater about 2 kW
    static final BigDecimal HEATER_ABOVE = new BigDecimal("100");
    static final Duration PUBLISH_TIMEOUT = Duration.ofSeconds(5);

    private final PreheatPlug plug;
    private final NotificationPublisher notificationPublisher;

    //an episode was acted on: no second off until the plug was seen out of the unguarded state
    private final AtomicBoolean acted = new AtomicBoolean();

    //never fails
    Mono<Void> check(final PlugReading reading, final boolean preheatOpen) {
        return Mono.just(reading)
            .filter(PlugReading::reachable)
            .filter(answered -> unbounded(answered, preheatOpen))
            .switchIfEmpty(Mono.<PlugReading>fromRunnable(() -> clear(reading)))
            .filter(unguarded -> acted.compareAndSet(false, true))
            .flatMap(this::switchedOff);
    }

    private Mono<Void> switchedOff(final PlugReading reading) {
        return plug.switchOff()
            .then(Mono.defer(() -> told("The preheat plug of the sauna drew " + reading.power()
                + " W with no timer and no preheat of the service - switched off")))
            .onErrorResume(failure -> told("The preheat plug of the sauna draws " + reading.power()
                + " W with no timer and no preheat of the service, and did not take the off: " + failure.getMessage()));
    }

    private Mono<Void> told(final String text) {
        log.warn("{}", text);
        return notificationPublisher.publishAlert(text)
            .timeout(PUBLISH_TIMEOUT)
            .onErrorResume(this::notTold);
    }

    private Mono<Void> notTold(final Throwable failure) {
        log.warn("The guard of the preheat plug could not tell the technical channel: {}", failure.getMessage());
        return Mono.empty();
    }

    //a plug that answered and is out of the unguarded state ends the episode; a plug that did not answer says nothing
    private void clear(final PlugReading reading) {
        if (reading.reachable()) {
            acted.set(false);
        }
    }

    private static boolean unbounded(final PlugReading reading, final boolean preheatOpen) {
        return reading.isOn()
            && reading.power() != null
            && reading.power().compareTo(HEATER_ABOVE) > 0
            && reading.safetyOffAt() == null
            && !preheatOpen;
    }
}
