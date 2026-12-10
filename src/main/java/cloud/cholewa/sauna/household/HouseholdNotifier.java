package cloud.cholewa.sauna.household;

import cloud.cholewa.commons.notification.NotificationPublisher;
import cloud.cholewa.home.model.HouseholdNotification;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

/**
 * Tells the household (HAS-594) - the household category of the notification exchange, the JSON
 * {@link HouseholdNotification} of smart-home-sdk 1.31.0 worded in Polish by notification-service 0.20.0 (Discord and
 * Web Push, never an SMS): the sauna lit, ready, or not warming up. A copy of the
 * notifier of heating-service (two copies - the commons rule needs more than three).
 * <p>
 * Never fails nor stalls what it reports on: {@code true} once the broker confirmed the message (the correlated
 * confirms of {@link NotificationPublisher#publishHousehold(String)}), {@code false} when it could not be told - a WARN,
 * the publish cut off after {@link #PUBLISH_TIMEOUT}. The caller marks a message told only by {@code true} and tries
 * again with the next reading.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HouseholdNotifier {

    //a few seconds: told from the pass of the probe, two at most within SessionTracker.TELL_LIMIT
    static final Duration PUBLISH_TIMEOUT = Duration.ofSeconds(3);

    private final NotificationPublisher notificationPublisher;
    private final JsonMapper jsonMapper;

    public Mono<Boolean> tell(final HouseholdNotification notification) {
        return Mono.fromCallable(() -> jsonMapper.writeValueAsString(notification))
            .flatMap(notificationPublisher::publishHousehold)
            .timeout(PUBLISH_TIMEOUT)
            .then(Mono.fromCallable(() -> told(notification)))
            .onErrorResume(failure -> notTold(notification, failure));
    }

    private static boolean told(final HouseholdNotification notification) {
        log.info("The household told: {} at {} C", notification.getEvent().getValue(), notification.getTemperature());
        return true;
    }

    private static Mono<Boolean> notTold(final HouseholdNotification notification, final Throwable failure) {
        log.warn("The household could not be told: {} - {}", notification.getEvent().getValue(), failure.toString());
        return Mono.just(false);
    }
}
