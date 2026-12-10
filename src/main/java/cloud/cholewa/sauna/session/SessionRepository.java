package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.api.model.SessionsReply;
import cloud.cholewa.sauna.api.model.StatisticsReply;
import cloud.cholewa.sauna.probe.CabinReading;
import io.r2dbc.spi.Readable;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.r2dbc.core.DatabaseClient.GenericExecuteSpec;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.Set;

/**
 * The table sauna_session (HAS-593, V3; what the household was told of a session V4, HAS-594) and what a start of the
 * pod reads back of the cabin. One statement a call, so a call holds one connection of the pool of 2 for one round
 * trip. PostgreSQL only - {@code SessionRepositoryTest} runs it in Docker on the tables the migrations create. The
 * times are stored as the wall-clock time of the house (the zone of the clock); the rules work on instants.
 */
@Repository
@RequiredArgsConstructor
public class SessionRepository {

    private static final String COLUMNS = """
        id, started_at, start_temperature, ready_at, peak_temperature, peak_at, ended_at, ended_by, told_started,
        told_ready, told_stalled
        """;

    private static final String INSERT = """
        INSERT INTO sauna_session (started_at, start_temperature, ready_at, peak_temperature, peak_at, ended_at,
                                   ended_by, told_started, told_ready, told_stalled)
        VALUES (:startedAt, :startTemperature, :readyAt, :peakTemperature, :peakAt, :endedAt, :endedBy, :toldStarted,
                :toldReady, :toldStalled)
        RETURNING id
        """;

    //the start and its temperature never change; a notice told is never untold (HAS-594) - a flag whose own write
    //failed is written with the next change of the row
    private static final String UPDATE = """
        UPDATE sauna_session
        SET ready_at = :readyAt, peak_temperature = :peakTemperature, peak_at = :peakAt, ended_at = :endedAt,
            ended_by = :endedBy, told_started = told_started OR :toldStarted, told_ready = told_ready OR :toldReady,
            told_stalled = told_stalled OR :toldStalled
        WHERE id = :id
        """;

    private static final String OPEN = "SELECT " + COLUMNS + " FROM sauna_session WHERE ended_at IS NULL";

    //the last session that ended, if not by cooling and the cabin has not been below the bound since its end - judged on
    //the stored readings
    private static final String REARMABLE = """
        WITH last AS (SELECT %s
                      FROM sauna_session
                      WHERE ended_at IS NOT NULL
                      ORDER BY ended_at DESC
                      LIMIT 1)
        SELECT *
        FROM last
        WHERE ended_by <> 'cooled'
          AND NOT EXISTS (SELECT 1
                          FROM cabin_temperature
                          WHERE measured_at >= last.ended_at
                            AND celsius < :rearmBelow)
        """.formatted(COLUMNS);

    //the stored readings since a time, only those after the last end - a rise is never measured from before an end
    private static final String READINGS_SINCE = """
        SELECT celsius, measured_at
        FROM cabin_temperature
        WHERE measured_at >= :since
          AND measured_at > coalesce((SELECT max(ended_at) FROM sauna_session), TIMESTAMP '-infinity')
        ORDER BY measured_at
        """;

    private static final String STARTED_WITHIN = "SELECT " + COLUMNS + """
         FROM sauna_session
        WHERE started_at >= :from
          AND started_at < :to
        ORDER BY started_at
        """;

    //per month of the start and, as the row whose month is null, in total - ROLLUP gives the total also without a row
    private static final String STATISTICS = """
        SELECT to_char(date_trunc('month', started_at), 'YYYY-MM') AS month,
               count(*) AS sessions,
               round(avg(extract(epoch FROM ready_at - started_at))) AS to_ready,
               round(avg(extract(epoch FROM ended_at - started_at))) AS length,
               round(avg(peak_temperature), 2) AS average_peak,
               max(peak_temperature) AS highest_peak
        FROM sauna_session
        GROUP BY ROLLUP (date_trunc('month', started_at))
        ORDER BY date_trunc('month', started_at) NULLS LAST
        """;

    private final DatabaseClient databaseClient;
    private final Clock clock;

    //the stored session: an insert gives it its id, an update keeps it
    public Mono<SaunaSession> save(final SaunaSession session) {
        return session.id() == null ? insert(session) : update(session);
    }

    public Mono<SaunaSession> open() {
        return databaseClient.sql(OPEN)
            .map(this::session)
            .one();
    }

    public Mono<SaunaSession> rearmable(final BigDecimal rearmBelow) {
        return databaseClient.sql(REARMABLE)
            .bind("rearmBelow", rearmBelow)
            .map(this::session)
            .one();
    }

    public Flux<CabinReading> readingsSince(final Instant since) {
        return databaseClient.sql(READINGS_SINCE)
            .bind("since", local(since))
            .map(this::reading)
            .all();
    }

    //the sessions started within [from, to), the oldest first
    public Flux<SessionsReply.Session> startedWithin(final LocalDateTime from, final LocalDateTime to) {
        return databaseClient.sql(STARTED_WITHIN)
            .bind("from", from)
            .bind("to", to)
            .map(SessionRepository::sessionReply)
            .all();
    }

    //the months, the oldest first, and last the total
    public Flux<StatisticsReply.Figures> statistics() {
        return databaseClient.sql(STATISTICS)
            .map(SessionRepository::figures)
            .all();
    }

    private Mono<SaunaSession> insert(final SaunaSession session) {
        final GenericExecuteSpec start = databaseClient.sql(INSERT)
            .bind("startedAt", local(session.startedAt()))
            .bind("startTemperature", session.startTemperature());
        return bindChanging(start, session)
            .map(row -> row.get("id", Long.class))
            .one()
            .map(session::withId);
    }

    //a row that is gone is a failed store, never a stored one
    private Mono<SaunaSession> update(final SaunaSession session) {
        return bindChanging(databaseClient.sql(UPDATE).bind("id", session.id()), session)
            .fetch().rowsUpdated()
            .filter(rows -> rows > 0)
            .switchIfEmpty(Mono.error(() -> new IllegalStateException("No session " + session.id() + " to update")))
            .thenReturn(session);
    }

    //the columns a session changes after its start, and what the household was told of it
    private GenericExecuteSpec bindChanging(final GenericExecuteSpec spec, final SaunaSession session) {
        GenericExecuteSpec bound = spec
            .bind("peakTemperature", session.peakTemperature())
            .bind("peakAt", local(session.peakAt()));
        bound = nullable(bound, "readyAt", localOrNull(session.readyAt()), LocalDateTime.class);
        bound = nullable(bound, "endedAt", localOrNull(session.endedAt()), LocalDateTime.class);
        bound = nullable(bound, "endedBy", session.endedBy() != null ? session.endedBy().value() : null, String.class);
        return bound
            .bind("toldStarted", session.wasTold(Notice.STARTED))
            .bind("toldReady", session.wasTold(Notice.READY))
            .bind("toldStalled", session.wasTold(Notice.STALLED));
    }

    private static <T> GenericExecuteSpec nullable(
        final GenericExecuteSpec spec,
        final String name,
        final T value,
        final Class<T> type
    ) {
        return value != null ? spec.bind(name, value) : spec.bindNull(name, type);
    }

    private SaunaSession session(final Readable row) {
        final String endedBy = row.get("ended_by", String.class);
        return new SaunaSession(
            row.get("id", Long.class),
            instant(row.get("started_at", LocalDateTime.class)),
            row.get("start_temperature", BigDecimal.class),
            instant(row.get("ready_at", LocalDateTime.class)),
            row.get("peak_temperature", BigDecimal.class),
            instant(row.get("peak_at", LocalDateTime.class)),
            instant(row.get("ended_at", LocalDateTime.class)),
            endedBy != null ? EndedBy.of(endedBy) : null,
            told(row));
    }

    private static Set<Notice> told(final Readable row) {
        final Set<Notice> told = EnumSet.noneOf(Notice.class);
        if (Boolean.TRUE.equals(row.get("told_started", Boolean.class))) {
            told.add(Notice.STARTED);
        }
        if (Boolean.TRUE.equals(row.get("told_ready", Boolean.class))) {
            told.add(Notice.READY);
        }
        if (Boolean.TRUE.equals(row.get("told_stalled", Boolean.class))) {
            told.add(Notice.STALLED);
        }
        return told;
    }

    private CabinReading reading(final Readable row) {
        return new CabinReading(row.get("celsius", BigDecimal.class), instant(row.get("measured_at", LocalDateTime.class)));
    }

    private static SessionsReply.Session sessionReply(final Readable row) {
        return new SessionsReply.Session(
            seconds(row.get("started_at", LocalDateTime.class)),
            row.get("start_temperature", BigDecimal.class),
            seconds(row.get("ready_at", LocalDateTime.class)),
            row.get("peak_temperature", BigDecimal.class),
            seconds(row.get("peak_at", LocalDateTime.class)),
            seconds(row.get("ended_at", LocalDateTime.class)),
            row.get("ended_by", String.class));
    }

    private static StatisticsReply.Figures figures(final Readable row) {
        return new StatisticsReply.Figures(
            row.get("month", String.class),
            row.get("sessions", Long.class),
            wholeSeconds(row.get("to_ready", BigDecimal.class)),
            wholeSeconds(row.get("length", BigDecimal.class)),
            row.get("average_peak", BigDecimal.class),
            row.get("highest_peak", BigDecimal.class));
    }

    private LocalDateTime local(final Instant at) {
        return LocalDateTime.ofInstant(at, clock.getZone());
    }

    //a column that may be NULL, bound by bindNull
    private LocalDateTime localOrNull(final Instant at) {
        return at != null ? local(at) : null;
    }

    private Instant instant(final LocalDateTime at) {
        return at != null ? at.atZone(clock.getZone()).toInstant() : null;
    }

    private static LocalDateTime seconds(final LocalDateTime at) {
        return at != null ? at.truncatedTo(ChronoUnit.SECONDS) : null;
    }

    private static Long wholeSeconds(final BigDecimal seconds) {
        return seconds != null ? seconds.longValueExact() : null;
    }
}
