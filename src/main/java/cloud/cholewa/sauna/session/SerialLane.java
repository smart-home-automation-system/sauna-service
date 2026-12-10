package cloud.cholewa.sauna.session;

import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Runs reactive work one at a time, in the order it was subscribed (HAS-593): the readings of the probe and an end from
 * the dashboard change the same session, and each change is read from memory, written to the database and only then
 * kept - two at once would write over each other. A work starts once the one before it completed, failed or was
 * cancelled; its own failure is its caller's and never stops the lane. The preheat plug (HAS-595) keeps a lane of its
 * own: its poll and a command from the dashboard change the same open preheat.
 */
public final class SerialLane {

    private final AtomicReference<Mono<Void>> last = new AtomicReference<>(Mono.empty());

    public <T> Mono<T> run(final Supplier<Mono<T>> work) {
        return Mono.defer(() -> queued(work));
    }

    private <T> Mono<T> queued(final Supplier<Mono<T>> work) {
        final Sinks.Empty<Void> done = Sinks.empty();
        final Mono<Void> before = last.getAndSet(done.asMono());
        return before
            .then(Mono.defer(work))
            .doFinally(signal -> release(before, done));
    }

    //a work cancelled while it waited must not let the next one start before the one it waited for is done. No error
    //consumer: before is the signal of a Sinks.Empty that only ever completes
    private static void release(final Mono<Void> before, final Sinks.Empty<Void> done) {
        before.doFinally(signal -> done.tryEmitEmpty()).subscribe();
    }
}
