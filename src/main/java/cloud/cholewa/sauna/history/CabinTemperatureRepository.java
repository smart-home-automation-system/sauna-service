package cloud.cholewa.sauna.history;

import cloud.cholewa.sauna.api.model.TemperatureHistoryReply;
import io.r2dbc.spi.Readable;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * The table cabin_temperature (HAS-592, V2). One statement a call, so a call holds one connection of the pool of 2 for
 * one round trip. PostgreSQL only - {@code CabinTemperatureRepositoryTest} runs it in Docker on the table the migration
 * creates.
 * <p>
 * The history is the query of the history of weather-service: measured_at is the wall-clock time of the house without
 * a zone, and the epoch of such a value counts from its own midnight, so a bucket that divides a day starts on the clock
 * of the house (18:00, 18:01, ...) whatever {@code from} is. The database aggregates: a month is a few thousand rows,
 * read through the index on measured_at.
 */
@Repository
@RequiredArgsConstructor
public class CabinTemperatureRepository {

    private static final String INSERT = """
        INSERT INTO cabin_temperature (celsius, measured_at)
        VALUES (:celsius, :measuredAt)
        """;

    private static final String DELETE_OLDER_THAN = """
        DELETE FROM cabin_temperature
        WHERE measured_at < :before
        """;

    private static final String HISTORY = """
        SELECT TIMESTAMP 'epoch'
                   + floor(extract(epoch FROM measured_at) / :bucketSeconds) * :bucketSeconds * INTERVAL '1 second' AS at,
               round(avg(celsius), 2) AS avg,
               min(celsius) AS min,
               max(celsius) AS max
        FROM cabin_temperature
        WHERE measured_at >= :from
          AND measured_at < :to
        GROUP BY at
        ORDER BY at
        """;

    private final DatabaseClient databaseClient;

    public Mono<Void> insert(final BigDecimal celsius, final LocalDateTime measuredAt) {
        return databaseClient.sql(INSERT)
            .bind("celsius", celsius)
            .bind("measuredAt", measuredAt)
            .fetch().rowsUpdated().then();
    }

    //the number of rows deleted
    public Mono<Long> deleteOlderThan(final LocalDateTime before) {
        return databaseClient.sql(DELETE_OLDER_THAN)
            .bind("before", before)
            .fetch().rowsUpdated();
    }

    //the buckets of [from, to) that hold a stored reading, the oldest first
    public Flux<TemperatureHistoryReply.Point> history(
        final LocalDateTime from,
        final LocalDateTime to,
        final long bucketSeconds
    ) {
        return databaseClient.sql(HISTORY)
            .bind("bucketSeconds", bucketSeconds)
            .bind("from", from)
            .bind("to", to)
            .map(CabinTemperatureRepository::point)
            .all();
    }

    private static TemperatureHistoryReply.Point point(final Readable row) {
        return new TemperatureHistoryReply.Point(
            row.get("at", LocalDateTime.class),
            row.get("avg", BigDecimal.class),
            row.get("min", BigDecimal.class),
            row.get("max", BigDecimal.class));
    }
}
