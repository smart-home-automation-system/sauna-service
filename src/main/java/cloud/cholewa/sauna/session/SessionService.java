package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.api.model.SessionsReply;
import cloud.cholewa.sauna.api.model.StatisticsReply;
import cloud.cholewa.sauna.registry.HouseholdMembers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.List;

/**
 * The sessions of the sauna for the dashboard (HAS-593): the end by hand, the sessions of a range and the statistics.
 * Each read is one statement - a request holds one connection of the pool of 2, the other stays free for the probe.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionService {

    private final SessionTracker tracker;
    private final SessionRepository repository;
    private final HouseholdMembers members;

    //the member is checked first (a trace of who pressed, never a role); 409 NO_SESSION without an open session
    public Mono<Void> endByHand(final String member) {
        return members.known(member)
            .flatMap(this::endFor);
    }

    public Mono<SessionsReply> sessions(final LocalDateTime from, final LocalDateTime to) {
        return Mono.fromCallable(() -> new SessionRange(from, to))
            .flatMap(this::sessionsOf);
    }

    public Mono<StatisticsReply> statistics() {
        return repository.statistics()
            .collectList()
            .map(SessionService::statisticsOf);
    }

    private Mono<Void> endFor(final String member) {
        return tracker.end(EndedBy.DASHBOARD)
            .doOnNext(ended -> log.info("The session of the sauna started at {} ended by hand by {}",
                ended.startedAt(), member))
            .then();
    }

    private Mono<SessionsReply> sessionsOf(final SessionRange range) {
        return repository.startedWithin(range.from(), range.to())
            .collectList()
            .map(sessions -> new SessionsReply(range.from(), range.to(), sessions));
    }

    //the total is the last row of the statement, there whether or not any session was stored
    private static StatisticsReply statisticsOf(final List<StatisticsReply.Figures> rows) {
        if (rows.isEmpty()) {
            return new StatisticsReply(List.of(), new StatisticsReply.Figures(null, 0, null, null, null, null));
        }
        return new StatisticsReply(rows.subList(0, rows.size() - 1), rows.getLast());
    }
}
