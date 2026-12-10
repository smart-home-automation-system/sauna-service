package cloud.cholewa.sauna.preheat;

import cloud.cholewa.sauna.config.PreheatProperties;
import cloud.cholewa.sauna.error.InvalidAutomationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

//The switch of the automation of the preheat (HAS-596): read once, changed in memory only after its store
@ExtendWith(MockitoExtension.class)
class AutomationSwitchTest {

    private static final PreheatProperties PROPERTIES = new PreheatProperties("192.0.2.43", Duration.ofHours(2),
        Duration.ofMinutes(135), Duration.ofHours(1), false);

    @Mock
    private AutomationRepository repository;

    @Test
    void should_read_the_switch_once() {
        final AutomationSwitch sut = new AutomationSwitch(repository, PROPERTIES);
        when(repository.enabled()).thenReturn(Mono.just(true));

        sut.enabled().as(StepVerifier::create).expectNext(true).verifyComplete();
        sut.enabled().as(StepVerifier::create).expectNext(true).verifyComplete();

        verify(repository, times(1)).enabled();
        assertThat(sut.known()).contains(true);
    }

    @Test
    void should_refuse_a_switch_without_its_value() {
        final AutomationSwitch sut = new AutomationSwitch(repository, PROPERTIES);

        sut.set(null).as(StepVerifier::create).expectError(InvalidAutomationException.class).verify();

        verifyNoInteractions(repository);
    }

    @Test
    void should_keep_the_switch_once_stored() {
        final AutomationSwitch sut = new AutomationSwitch(repository, PROPERTIES);
        when(repository.set(false)).thenReturn(Mono.empty());

        sut.set(false).as(StepVerifier::create).expectNext(false).verifyComplete();

        assertThat(sut.known()).contains(false);
    }

    //a failed store forgets the switch: read back from the table before the next use
    @Test
    void should_forget_the_switch_after_a_failed_store() {
        final AutomationSwitch sut = new AutomationSwitch(repository, PROPERTIES);
        when(repository.enabled()).thenReturn(Mono.just(true));
        when(repository.set(false)).thenReturn(Mono.error(new IllegalStateException("connection lost")));
        sut.enabled().block();

        sut.set(false).as(StepVerifier::create).expectError(IllegalStateException.class).verify();

        assertThat(sut.known()).isEmpty();
    }
}
