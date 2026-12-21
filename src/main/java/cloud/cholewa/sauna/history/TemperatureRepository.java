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
 * The tables of the temperatures (HAS-592 V2 {@code cabin_temperature}, HAS-603 V8 {@code vestibule_temperature}) - one
 * shape, the statements of each in {@link TemperatureSeries}. One statement a call, so a call holds one connection of
 * the pool of 2 for one round trip. PostgreSQL only - {@code TemperatureRepositoryTest} runs it in Docker on the tables
 * the migrations create.
 * <p>
 * The history is the query of the history of weather-service: measured_at is the wall-clock time of the house without
 * a zone, and the epoch of such a value counts from its own midnight, so a bucket that divides a day starts on the clock
 * of the house (18:00, 18:01, ...) whatever {@code from} is. The database aggregates: a month is a few thousand rows,
 * read through the index on measured_at.
 */
@Repository
@RequiredArgsConstructor
public class TemperatureRepository {

    private final DatabaseClient databaseClient;

    public Mono<Void> insert(final TemperatureSeries series, final BigDecimal celsius, final LocalDateTime measuredAt) {
        return databaseClient.sql(series.insert())
            .bind("celsius", celsius)
            .bind("measuredAt", measuredAt)
            .fetch().rowsUpdated().then();
    }

    //the number of rows deleted
    public Mono<Long> deleteOlderThan(final TemperatureSeries series, final LocalDateTime before) {
        return databaseClient.sql(series.deleteOlderThan())
            .bind("before", before)
            .fetch().rowsUpdated();
    }

    //the buckets of [from, to) that hold a stored reading, the oldest first
    public Flux<TemperatureHistoryReply.Point> history(
        final TemperatureSeries series,
        final LocalDateTime from,
        final LocalDateTime to,
        final long bucketSeconds
    ) {
        return databaseClient.sql(series.history())
            .bind("bucketSeconds", bucketSeconds)
            .bind("from", from)
            .bind("to", to)
            .map(TemperatureRepository::point)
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
