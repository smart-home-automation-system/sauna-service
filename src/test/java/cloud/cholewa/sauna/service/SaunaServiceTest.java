package cloud.cholewa.sauna.service;

import cloud.cholewa.sauna.MovableClock;
import cloud.cholewa.sauna.api.model.SaunaReply;
import cloud.cholewa.sauna.probe.CabinProbe;
import cloud.cholewa.sauna.probe.CabinReading;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.mockito.Mockito.when;

//What GET /home/sauna answers (HAS-592): the last reading, stale after 3 min, nothing made up while there is none
@ExtendWith(MockitoExtension.class)
class SaunaServiceTest {

    //20:00 in Warsaw
    private static final Instant READ_AT = Instant.parse("2026-12-09T19:00:00Z");

    private final MovableClock clock = new MovableClock(READ_AT);

    @Mock
    private CabinProbe cabinProbe;

    @Test
    void should_answer_the_last_reading_with_its_local_time() {
        when(cabinProbe.last()).thenReturn(Optional.of(new CabinReading(new BigDecimal("64.13"), READ_AT)));
        clock.advance(Duration.ofMinutes(2).plusSeconds(59));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(new BigDecimal("64.13"), LocalDateTime.of(2026, 12, 9, 20, 0), false))
            .verifyComplete();
    }

    @Test
    void should_answer_the_time_of_the_reading_to_the_second() {
        when(cabinProbe.last())
            .thenReturn(Optional.of(new CabinReading(new BigDecimal("64.13"), READ_AT.plusMillis(459).plusNanos(574))));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(new BigDecimal("64.13"), LocalDateTime.of(2026, 12, 9, 20, 0), false))
            .verifyComplete();
    }

    @Test
    void should_mark_a_reading_of_three_minutes_ago_stale() {
        when(cabinProbe.last()).thenReturn(Optional.of(new CabinReading(new BigDecimal("64.13"), READ_AT)));
        clock.advance(Duration.ofMinutes(3));

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(new BigDecimal("64.13"), LocalDateTime.of(2026, 12, 9, 20, 0), true))
            .verifyComplete();
    }

    @Test
    void should_answer_no_temperature_and_stale_before_the_first_reading() {
        when(cabinProbe.last()).thenReturn(Optional.empty());

        state().as(StepVerifier::create)
            .expectNext(new SaunaReply(null, null, true))
            .verifyComplete();
    }

    //the reading and the time of the request, not of the call that built the Mono
    @Test
    void should_read_the_state_when_subscribed() {
        when(cabinProbe.last()).thenReturn(Optional.of(new CabinReading(new BigDecimal("64.13"), READ_AT)));
        final Mono<SaunaReply> state = state();
        clock.advance(Duration.ofMinutes(5));

        state.as(StepVerifier::create)
            .expectNext(new SaunaReply(new BigDecimal("64.13"), LocalDateTime.of(2026, 12, 9, 20, 0), true))
            .verifyComplete();
    }

    private Mono<SaunaReply> state() {
        return new SaunaService(cabinProbe, clock).state();
    }
}
