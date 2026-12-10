package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.api.model.SessionsReply;
import cloud.cholewa.sauna.api.model.StatisticsReply;
import cloud.cholewa.sauna.api.model.StatisticsReply.Figures;
import cloud.cholewa.sauna.error.InvalidRangeException;
import cloud.cholewa.sauna.error.UnknownMemberException;
import cloud.cholewa.sauna.registry.HouseholdMembers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

//The sessions for the dashboard (HAS-593): the member checked before the end, the range of the sessions and the total
//of the statistics
@ExtendWith(MockitoExtension.class)
class SessionServiceTest {

    private static final LocalDateTime FROM = LocalDateTime.of(2026, 12, 1, 0, 0);

    @Mock
    private SessionTracker tracker;
    @Mock
    private SessionRepository repository;
    @Mock
    private HouseholdMembers members;

    @Test
    void should_end_the_session_for_a_known_member() {
        when(members.known("anna")).thenReturn(Mono.just("Anna"));
        when(tracker.end(EndedBy.DASHBOARD)).thenReturn(Mono.just(new SaunaSession(1L, Instant.EPOCH,
            new BigDecimal("2.00"), null, new BigDecimal("2.00"), Instant.EPOCH, Instant.EPOCH, EndedBy.DASHBOARD)));

        sut().endByHand("anna").as(StepVerifier::create).verifyComplete();
    }

    @Test
    void should_not_end_the_session_for_an_unknown_member() {
        when(members.known("Ola")).thenReturn(Mono.error(new UnknownMemberException("Ola")));

        sut().endByHand("Ola").as(StepVerifier::create).verifyError(UnknownMemberException.class);

        verify(tracker, never()).end(any());
    }

    @Test
    void should_read_the_sessions_of_a_range() {
        final SessionsReply.Session session = new SessionsReply.Session(FROM.plusDays(6), new BigDecimal("2.31"), null,
            new BigDecimal("40.00"), FROM.plusDays(6), null, null);
        when(repository.startedWithin(FROM, FROM.plusDays(366))).thenReturn(Flux.just(session));

        sut().sessions(FROM, FROM.plusDays(366)).as(StepVerifier::create)
            .expectNext(new SessionsReply(FROM, FROM.plusDays(366), List.of(session)))
            .verifyComplete();
    }

    @ParameterizedTest
    @CsvSource({
        "2026-12-01T00:00, 2026-12-01T00:00",
        "2026-12-02T00:00, 2026-12-01T00:00",
        "2026-12-01T00:00, 2027-12-02T00:01",
        "1999-12-31T00:00, 2000-01-01T00:00"
    })
    void should_refuse_a_range_it_does_not_answer(final LocalDateTime from, final LocalDateTime to) {
        sut().sessions(from, to).as(StepVerifier::create).verifyError(InvalidRangeException.class);

        verifyNoInteractions(repository);
    }

    @Test
    void should_answer_the_months_and_the_total() {
        final Figures december = new Figures("2026-12", 2, 1500L, 6000L, new BigDecimal("80.00"),
            new BigDecimal("100.00"));
        final Figures total = new Figures(null, 2, 1500L, 6000L, new BigDecimal("80.00"), new BigDecimal("100.00"));
        when(repository.statistics()).thenReturn(Flux.just(december, total));

        sut().statistics().as(StepVerifier::create)
            .assertNext(reply -> assertThat(reply).isEqualTo(new StatisticsReply(List.of(december), total)))
            .verifyComplete();
    }

    private SessionService sut() {
        return new SessionService(tracker, repository, members);
    }
}
