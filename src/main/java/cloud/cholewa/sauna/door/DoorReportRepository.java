package cloud.cholewa.sauna.door;

import io.r2dbc.spi.Readable;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;

/**
 * The table sauna_door_event (HAS-605, V7): the reports of the entrance door. One statement a call. The times are
 * stored as the wall-clock time of the house (the zone of the clock), as sauna_session stores them.
 */
@Repository
@RequiredArgsConstructor
public class DoorReportRepository {

    private static final String INSERT = "INSERT INTO sauna_door_event (reported_at, state) VALUES (:reportedAt, :state)";

    private static final String LAST = """
        SELECT reported_at, state
        FROM sauna_door_event
        ORDER BY reported_at DESC, id DESC
        LIMIT 1
        """;

    private final DatabaseClient databaseClient;
    private final Clock clock;

    public Mono<Void> save(final DoorReport report) {
        return databaseClient.sql(INSERT)
            .bind("reportedAt", LocalDateTime.ofInstant(report.at(), clock.getZone()))
            .bind("state", report.state().getValue())
            .then();
    }

    //empty while the door never reported
    public Mono<DoorReport> last() {
        return databaseClient.sql(LAST)
            .map(this::report)
            .one();
    }

    private DoorReport report(final Readable row) {
        return new DoorReport(
            DoorState.of(row.get("state", String.class)),
            instant(row.get("reported_at", LocalDateTime.class)));
    }

    private Instant instant(final LocalDateTime at) {
        return at.atZone(clock.getZone()).toInstant();
    }
}
