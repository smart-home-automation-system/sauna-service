package cloud.cholewa.sauna.probe;

import cloud.cholewa.commons.notification.NotificationPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;

/**
 * Tells the technical channel when the probe of the cabin falls silent (HAS-592): one alert once its reads have been
 * failing for {@link #SILENT_AFTER}, one info when it is read again - no reminder. Judged by whole passes (HAS-109):
 * every pass is one read, so a pass that failed its read is a failed pass, a pass that read the probe ends the silence.
 * <ul>
 * <li>the alert is due at the end of a failed pass once the first failed pass of the silence lies
 * {@link #SILENT_AFTER} back; one that did not get through is tried again at the end of the next failed pass;</li>
 * <li>the return is told at the end of the first pass after a read that ended a silence the channel was told about,
 * whatever that pass was like - a return that did not get through is tried again with the next pass. A silence whose
 * alert was due and never got through (the broker down too) is told with its return, afterwards. A silence that ended
 * before its alert was due is told to nobody, only logged.</li>
 * </ul>
 * The notice neither fails nor stalls the pass: {@link #report()} never signals an error and gives up after
 * {@link #PUBLISH_TIMEOUT}. The state lives in memory: after a restart in the middle of a silence the new pod counts
 * from its own first failed read and tells the silence once more - a duplicate, never a silence.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProbeSilenceMonitor {

    static final Duration SILENT_AFTER = Duration.ofMinutes(10);
    //the publisher bounds the wait for the confirm of the broker, not a send that hangs before it; well below the
    //bound of the pass (CabinProbe.LIMIT)
    static final Duration PUBLISH_TIMEOUT = Duration.ofSeconds(10);

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final NotificationPublisher notificationPublisher;
    private final Clock clock;

    //the first failed read of the silence going on; null while the probe is read
    private Instant silentSince;
    //the last pass failed its read
    private boolean lastPassFailed;
    //the alert of the silence going on was due at the end of a failed pass and has not got through yet
    private boolean alertDue;
    //the start of the silence the channel was told about - or, when its alert never got through, is to hear of with the
    //return; null when there is nothing to take back
    private Instant toldSince;
    //the read that ended that silence, its return not told yet
    private Instant returnedAt;

    //the probe answered with a reading
    public synchronized void answered(final Instant at) {
        if (alertDue && toldSince == null) {
            toldSince = silentSince;
        }
        if (silentSince != null && toldSince == null) {
            log.info("The cabin probe is read again, silent since {}", time(silentSince));
        }
        if (toldSince != null && returnedAt == null) {
            returnedAt = at;
        }
        silentSince = null;
        lastPassFailed = false;
        alertDue = false;
    }

    //a read that failed - the device did not answer, or answered without a reading. The first of a silence at WARN, the
    //others of it at DEBUG: a pass every 30 s would otherwise fill the log of a night without the probe
    public synchronized void failed(final Instant at, final Throwable failure) {
        if (silentSince == null) {
            silentSince = at;
            log.warn("The cabin probe could not be read, the last reading holds: {}", failure.toString());
        } else {
            log.debug("The cabin probe could not be read again: {}", failure.toString());
        }
        lastPassFailed = true;
    }

    /**
     * Closes the pass and publishes what is due, if anything. Deferred: the pass is built anew for every run, and the
     * time and the state are read when it is subscribed. Completes after {@link #PUBLISH_TIMEOUT} at the latest and
     * never with an error.
     */
    public Mono<Void> report() {
        return Mono.defer(this::due)
            .timeout(PUBLISH_TIMEOUT)
            .onErrorResume(this::notPublished);
    }

    private Mono<Void> due() {
        final Due due = closePass(clock.instant());
        if (due.returnedAt() != null) {
            return notificationPublisher.publishInfo(returnText(due.toldSince(), due.returnedAt()))
                .doOnSuccess(done -> returnTold());
        }
        return due.alertSince() != null
            ? notificationPublisher.publishAlert(alertText(due.alertSince(), due.closedAt()))
                .doOnSuccess(done -> silenceTold(due.alertSince(), due.closedAt()))
            : Mono.empty();
    }

    private synchronized Due closePass(final Instant now) {
        alertDue = alertDue || toldSince == null && lastPassFailed && silentSince != null
            && !Duration.between(silentSince, now).minus(SILENT_AFTER).isNegative();
        return new Due(now, alertDue && lastPassFailed ? silentSince : null, toldSince, returnedAt);
    }

    private synchronized void silenceTold(final Instant since, final Instant now) {
        toldSince = since;
        alertDue = false;
        log.warn("The silence of the cabin probe was told: silent since {} ({})", time(since), span(since, now));
    }

    private synchronized void returnTold() {
        log.info("The return of the cabin probe was told: silent from {} to {}", time(toldSince), time(returnedAt));
        toldSince = null;
        returnedAt = null;
    }

    private Mono<Void> notPublished(final Throwable failure) {
        log.error("The notice about the cabin probe was not published, it is tried again with the next pass: {}",
            failure.toString());
        return Mono.empty();
    }

    private String alertText(final Instant since, final Instant now) {
        return "The cabin probe of the sauna has not been read since " + time(since) + " (" + span(since, now) + ")."
            + " The temperature of the sauna is not known.";
    }

    private String returnText(final Instant since, final Instant until) {
        return "The cabin probe of the sauna is read again. It was silent from " + time(since) + " to " + time(until)
            + " (" + span(since, until) + ").";
    }

    private String time(final Instant instant) {
        return TIME.format(instant.atZone(clock.getZone()));
    }

    private static String span(final Instant since, final Instant until) {
        final Duration duration = Duration.between(since, until);
        final long hours = duration.toHours();
        final int minutes = duration.toMinutesPart();
        return hours == 0 ? minutes + " min" : hours + " h " + minutes + " min";
    }

    //what the end of a pass has to publish: the alert of a silence since alertSince, or the return of the silence since
    //toldSince, ended at returnedAt - the return first
    private record Due(Instant closedAt, Instant alertSince, Instant toldSince, Instant returnedAt) {
    }
}
