package cloud.cholewa.sauna.preheat;

import io.r2dbc.spi.Readable;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.r2dbc.core.DatabaseClient.GenericExecuteSpec;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;

/**
 * The table sauna_preheat (HAS-595, V5): the open preheat, so a restart keeps its reason and start. One statement a call.
 * The times are stored as the wall-clock time of the house (the zone of the clock), as sauna_session stores them.
 */
@Repository
@RequiredArgsConstructor
public class PreheatRepository {

    private static final String OPEN = """
        SELECT id, started_at, reason, started_by FROM sauna_preheat WHERE ended_at IS NULL
        """;

    private static final String INSERT = """
        INSERT INTO sauna_preheat (started_at, reason, started_by)
        VALUES (:startedAt, :reason, :startedBy)
        RETURNING id
        """;

    private static final String END = """
        UPDATE sauna_preheat SET ended_at = :endedAt, ended_by = :endedBy WHERE id = :id AND ended_at IS NULL
        """;

    private final DatabaseClient databaseClient;
    private final Clock clock;

    public Mono<Preheat> open() {
        return databaseClient.sql(OPEN)
            .map(this::preheat)
            .one();
    }

    public Mono<Preheat> insert(final Preheat preheat) {
        final GenericExecuteSpec spec = databaseClient.sql(INSERT)
            .bind("startedAt", local(preheat.startedAt()))
            .bind("reason", preheat.reason().getValue());
        return startedBy(spec, preheat.startedBy())
            .map(row -> row.get("id", Long.class))
            .one()
            .map(preheat::withId);
    }

    //a row that is gone or already ended is a failed store, never a stored end
    public Mono<Void> end(final Preheat preheat, final Instant at, final PreheatEnd by) {
        return databaseClient.sql(END)
            .bind("id", preheat.id())
            .bind("endedAt", local(at))
            .bind("endedBy", by.getValue())
            .fetch().rowsUpdated()
            .filter(rows -> rows > 0)
            .switchIfEmpty(Mono.error(() -> new IllegalStateException("No open preheat " + preheat.id() + " to end")))
            .then();
    }

    private static GenericExecuteSpec startedBy(final GenericExecuteSpec spec, final String member) {
        return member != null ? spec.bind("startedBy", member) : spec.bindNull("startedBy", String.class);
    }

    private Preheat preheat(final Readable row) {
        return new Preheat(
            row.get("id", Long.class),
            instant(row.get("started_at", LocalDateTime.class)),
            PreheatReason.of(row.get("reason", String.class)),
            row.get("started_by", String.class));
    }

    private LocalDateTime local(final Instant at) {
        return LocalDateTime.ofInstant(at, clock.getZone());
    }

    private Instant instant(final LocalDateTime at) {
        return at.atZone(clock.getZone()).toInstant();
    }
}
