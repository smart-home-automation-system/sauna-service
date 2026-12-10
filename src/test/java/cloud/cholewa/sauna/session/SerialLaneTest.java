package cloud.cholewa.sauna.session;

import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

//One work at a time, in the order of subscription (HAS-593): a reading and an end by hand never change the session at once
class SerialLaneTest {

    private final SerialLane sut = new SerialLane();
    private final List<String> started = new ArrayList<>();

    @Test
    void should_start_a_work_only_once_the_one_before_completed() {
        final Sinks.One<String> first = Sinks.one();
        final List<String> results = new ArrayList<>();

        sut.run(() -> work("first", first.asMono())).subscribe(results::add);
        sut.run(() -> work("second", Mono.just("2"))).subscribe(results::add);

        assertThat(started).containsExactly("first");
        first.tryEmitValue("1");
        assertThat(started).containsExactly("first", "second");
        assertThat(results).containsExactly("1", "2");
    }

    @Test
    void should_go_on_after_a_work_that_failed() {
        sut.run(() -> Mono.error(new IllegalStateException("failed"))).as(StepVerifier::create)
            .verifyError(IllegalStateException.class);

        sut.run(() -> Mono.just("next")).as(StepVerifier::create).expectNext("next").verifyComplete();
    }

    //a work cancelled while it waited must not let the next one in before the one it waited for is done
    @Test
    void should_keep_the_order_when_a_waiting_work_is_cancelled() {
        final Sinks.One<String> first = Sinks.one();

        sut.run(() -> work("first", first.asMono())).subscribe();
        sut.run(() -> work("cancelled", Mono.just("x"))).subscribe().dispose();
        sut.run(() -> work("third", Mono.just("3"))).subscribe();

        assertThat(started).containsExactly("first");
        first.tryEmitValue("1");
        assertThat(started).containsExactly("first", "third");
    }

    private Mono<String> work(final String name, final Mono<String> result) {
        started.add(name);
        return result;
    }
}
