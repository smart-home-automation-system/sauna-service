package cloud.cholewa.sauna.preheat;

import cloud.cholewa.commons.notification.NotificationPublisher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

//The guard of the preheat plug (HAS-595, owner 2026-12-10): a heater with no bound switched off once an episode, the
//technical channel told; a small draw, a running timer and an open preheat left alone
@ExtendWith(MockitoExtension.class)
class PreheatGuardTest {

    private static final Instant AT = Instant.parse("2026-12-10T18:00:00Z");
    private static final PlugReading UNBOUNDED = new PlugReading(true, true, new BigDecimal("1845.2"), null, AT);

    @Mock
    private PreheatPlug plug;
    @Mock
    private NotificationPublisher notificationPublisher;

    @Test
    void should_switch_off_a_heater_with_no_timer_and_no_preheat_once_an_episode() {
        when(plug.switchOff()).thenReturn(Mono.empty());
        when(notificationPublisher.publishAlert(any())).thenReturn(Mono.empty());
        final PreheatGuard sut = new PreheatGuard(plug, notificationPublisher);

        sut.check(UNBOUNDED, false).as(StepVerifier::create).verifyComplete();
        sut.check(UNBOUNDED, false).as(StepVerifier::create).verifyComplete();

        verify(plug, times(1)).switchOff();
        verify(notificationPublisher).publishAlert(
            "The preheat plug of the sauna drew 1845.2 W with no timer and no preheat of the service - switched off");
    }

    //the plug seen out of that state ends the episode; the next one is acted on again
    @Test
    void should_act_again_after_the_plug_was_seen_bounded() {
        when(plug.switchOff()).thenReturn(Mono.empty());
        when(notificationPublisher.publishAlert(any())).thenReturn(Mono.empty());
        final PreheatGuard sut = new PreheatGuard(plug, notificationPublisher);

        sut.check(UNBOUNDED, false).as(StepVerifier::create).verifyComplete();
        sut.check(new PlugReading(true, false, new BigDecimal("0.0"), null, AT), false).as(StepVerifier::create)
            .verifyComplete();
        sut.check(UNBOUNDED, false).as(StepVerifier::create).verifyComplete();

        verify(plug, times(2)).switchOff();
    }

    //an off the plug did not take is told and not repeated within the episode; a plug that does not answer meanwhile
    //does not end the episode
    @Test
    void should_tell_an_off_that_failed_and_not_repeat_it() {
        when(plug.switchOff()).thenReturn(Mono.error(new IllegalStateException("no answer")));
        when(notificationPublisher.publishAlert(any())).thenReturn(Mono.empty());
        final PreheatGuard sut = new PreheatGuard(plug, notificationPublisher);

        sut.check(UNBOUNDED, false).as(StepVerifier::create).verifyComplete();
        sut.check(PlugReading.unreachable(AT), false).as(StepVerifier::create).verifyComplete();
        sut.check(UNBOUNDED, false).as(StepVerifier::create).verifyComplete();

        verify(plug, times(1)).switchOff();
        verify(notificationPublisher).publishAlert(startsWith(
            "The preheat plug of the sauna draws 1845.2 W with no timer and no preheat of the service, and did not take"));
    }

    //a channel that cannot be told never fails the pass
    @Test
    void should_never_fail_when_the_channel_cannot_be_told() {
        when(plug.switchOff()).thenReturn(Mono.empty());
        when(notificationPublisher.publishAlert(any())).thenReturn(Mono.error(new IllegalStateException("no broker")));

        new PreheatGuard(plug, notificationPublisher).check(UNBOUNDED, false).as(StepVerifier::create)
            .verifyComplete();
    }

    @Test
    void should_leave_a_small_draw_a_running_timer_and_an_open_preheat_alone() {
        final PreheatGuard sut = new PreheatGuard(plug, notificationPublisher);

        sut.check(new PlugReading(true, true, new BigDecimal("3.4"), null, AT), false).as(StepVerifier::create)
            .verifyComplete();
        sut.check(new PlugReading(true, true, new BigDecimal("1845.2"), AT.plusSeconds(600), AT), false)
            .as(StepVerifier::create).verifyComplete();
        sut.check(UNBOUNDED, true).as(StepVerifier::create).verifyComplete();
        sut.check(new PlugReading(true, true, null, null, AT), false).as(StepVerifier::create).verifyComplete();
        sut.check(PlugReading.unreachable(AT), false).as(StepVerifier::create).verifyComplete();

        verify(plug, never()).switchOff();
        verifyNoInteractions(notificationPublisher);
    }
}
