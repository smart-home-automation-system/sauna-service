package cloud.cholewa.sauna.probe;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cloud.cholewa.commons.notification.NotificationPublishException;
import cloud.cholewa.commons.notification.NotificationPublisher;
import cloud.cholewa.sauna.MovableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

//The rules of the silence of the cabin probe (HAS-592): one alert after 10 min of failed passes, one info on the return,
//and a notice that neither fails nor stalls the pass
@ExtendWith(MockitoExtension.class)
class ProbeSilenceMonitorTest {

    private static final RuntimeException FAILURE = new IllegalStateException("no answer");
    //20:00 in Warsaw
    private final MovableClock clock = new MovableClock(Instant.parse("2026-12-09T19:00:00Z"));
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @Mock
    private NotificationPublisher notificationPublisher;

    private ProbeSilenceMonitor sut;

    @BeforeEach
    void setUp() {
        sut = new ProbeSilenceMonitor(notificationPublisher, clock);
        logs.start();
        ((Logger) LoggerFactory.getLogger(ProbeSilenceMonitor.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(ProbeSilenceMonitor.class)).detachAppender(logs);
    }

    @Test
    void should_tell_nothing_while_the_probe_is_read() {
        sut.answered(clock.instant());

        sut.report().as(StepVerifier::create).verifyComplete();

        verifyNoInteractions(notificationPublisher);
        assertThat(logs.list).isEmpty();
    }

    @Test
    void should_alert_once_the_reads_have_been_failing_for_ten_minutes() {
        when(notificationPublisher.publishAlert(anyString())).thenReturn(Mono.empty());

        failedPass();
        clock.advance(Duration.ofMinutes(9).plusSeconds(59));
        failedPass();
        verifyNoInteractions(notificationPublisher);

        clock.advance(Duration.ofSeconds(1));
        failedPass();
        clock.advance(Duration.ofHours(2));
        failedPass();

        verify(notificationPublisher).publishAlert("The cabin probe of the sauna has not been read since"
            + " 2026-12-09 20:00 (10 min). The temperature of the sauna is not known.");
        verifyNoMoreInteractions(notificationPublisher);
    }

    //the failed reads of a silence after the first one are at DEBUG: a night without the probe is 120 passes
    @Test
    void should_warn_only_of_the_first_failed_read_of_a_silence() {
        failedPass();
        clock.advance(Duration.ofSeconds(30));
        failedPass();

        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.WARN)
            .extracting(ILoggingEvent::getFormattedMessage)
            .containsExactly("The cabin probe could not be read, the last reading holds: "
                + "java.lang.IllegalStateException: no answer");
    }

    //a silence shorter than the limit is told to nobody, its end only logged
    @Test
    void should_tell_nobody_of_a_silence_that_ended_before_the_limit() {
        failedPass();
        clock.advance(Duration.ofMinutes(9));
        sut.answered(clock.instant());
        sut.report().as(StepVerifier::create).verifyComplete();
        clock.advance(Duration.ofMinutes(5));
        failedPass();

        verifyNoInteractions(notificationPublisher);
        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.INFO)
            .extracting(ILoggingEvent::getFormattedMessage)
            .containsExactly("The cabin probe is read again, silent since 2026-12-09 20:00");
    }

    //a read in the middle of a silence starts the count anew
    @Test
    void should_count_a_new_silence_from_its_own_first_failed_read() {
        failedPass();
        clock.advance(Duration.ofMinutes(6));
        sut.answered(clock.instant());
        clock.advance(Duration.ofMinutes(1));
        failedPass();
        clock.advance(Duration.ofMinutes(6));
        failedPass();

        verifyNoInteractions(notificationPublisher);
    }

    //a pass that read the probe does not alert, even after a long silence before it
    @Test
    void should_not_alert_at_the_end_of_a_pass_that_read_the_probe() {
        failedPass();
        clock.advance(Duration.ofMinutes(15));
        sut.answered(clock.instant());

        sut.report().as(StepVerifier::create).verifyComplete();

        verifyNoInteractions(notificationPublisher);
    }

    @Test
    void should_tell_the_return_of_a_silence_it_told_about() {
        when(notificationPublisher.publishAlert(anyString())).thenReturn(Mono.empty());
        when(notificationPublisher.publishInfo(anyString())).thenReturn(Mono.empty());
        toldSilence();

        clock.advance(Duration.ofMinutes(50));
        sut.answered(clock.instant());
        sut.report().as(StepVerifier::create).verifyComplete();
        clock.advance(Duration.ofSeconds(30));
        sut.answered(clock.instant());
        sut.report().as(StepVerifier::create).verifyComplete();

        verify(notificationPublisher).publishInfo("The cabin probe of the sauna is read again. It was silent from"
            + " 2026-12-09 20:00 to 2026-12-09 21:00 (1 h 0 min).");
        verify(notificationPublisher).publishAlert(anyString());
        verifyNoMoreInteractions(notificationPublisher);
    }

    //the broker down too: the alert is tried again at the end of the next failed pass, and the failure is an ERROR
    @Test
    void should_try_a_failed_alert_again_with_the_next_failed_pass() {
        when(notificationPublisher.publishAlert(anyString()))
            .thenReturn(Mono.error(new NotificationPublishException("refused")))
            .thenReturn(Mono.empty());

        failedPass();
        clock.advance(Duration.ofMinutes(10));
        failedPass();
        clock.advance(Duration.ofSeconds(30));
        failedPass();

        verify(notificationPublisher, times(2)).publishAlert(anyString());
        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.ERROR)
            .extracting(ILoggingEvent::getFormattedMessage)
            .containsExactly("The notice about the cabin probe was not published, it is tried again with the next"
                + " pass: cloud.cholewa.commons.notification.NotificationPublishException: refused");
    }

    //the alert never got through and the probe is back: the silence is still told, with its return
    @Test
    void should_tell_a_silence_whose_alert_never_got_through_with_its_return() {
        when(notificationPublisher.publishAlert(anyString()))
            .thenReturn(Mono.error(new NotificationPublishException("refused")));
        when(notificationPublisher.publishInfo(anyString())).thenReturn(Mono.empty());

        failedPass();
        clock.advance(Duration.ofMinutes(10));
        failedPass();
        clock.advance(Duration.ofMinutes(20));
        failedPass();
        clock.advance(Duration.ofMinutes(1));
        sut.answered(clock.instant());
        sut.report().as(StepVerifier::create).verifyComplete();

        verify(notificationPublisher).publishInfo("The cabin probe of the sauna is read again. It was silent from"
            + " 2026-12-09 20:00 to 2026-12-09 20:31 (31 min).");
        verify(notificationPublisher, times(2)).publishAlert(anyString());
        verifyNoMoreInteractions(notificationPublisher);
    }

    @Test
    void should_try_a_failed_return_again_with_the_next_pass() {
        when(notificationPublisher.publishAlert(anyString())).thenReturn(Mono.empty());
        when(notificationPublisher.publishInfo(anyString()))
            .thenReturn(Mono.error(new NotificationPublishException("refused")))
            .thenReturn(Mono.empty());
        toldSilence();

        sut.answered(clock.instant());
        sut.report().as(StepVerifier::create).verifyComplete();
        clock.advance(Duration.ofSeconds(30));
        failedPass();
        clock.advance(Duration.ofSeconds(30));
        failedPass();

        verify(notificationPublisher, times(2)).publishInfo(anyString());
        verify(notificationPublisher).publishAlert(anyString());
    }

    //a send that hangs: the pass goes on after PUBLISH_TIMEOUT, and the alert is tried again
    @Test
    void should_never_stall_the_pass_on_a_notice_that_hangs() {
        when(notificationPublisher.publishAlert(anyString())).thenReturn(Mono.never());
        failedPass();
        clock.advance(Duration.ofMinutes(10));
        sut.failed(clock.instant(), FAILURE);

        StepVerifier.withVirtualTime(sut::report)
            .thenAwait(ProbeSilenceMonitor.PUBLISH_TIMEOUT)
            .verifyComplete();

        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.ERROR).hasSize(1);
    }

    private void toldSilence() {
        failedPass();
        clock.advance(Duration.ofMinutes(10));
        failedPass();
    }

    private void failedPass() {
        sut.failed(clock.instant(), FAILURE);
        sut.report().as(StepVerifier::create).verifyComplete();
    }
}
