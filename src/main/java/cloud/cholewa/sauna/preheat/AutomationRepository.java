package cloud.cholewa.sauna.preheat;

import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

/**
 * The table sauna_preheat_automation (HAS-596, V6): the switch of the automation of the preheat, one row. One statement a
 * call.
 */
@Repository
@RequiredArgsConstructor
public class AutomationRepository {

    private static final String ENABLED = "SELECT enabled FROM sauna_preheat_automation WHERE id = 1";
    private static final String SET = "UPDATE sauna_preheat_automation SET enabled = :enabled WHERE id = 1";

    private final DatabaseClient databaseClient;

    //a table without its row is a failed read, never a switch off
    public Mono<Boolean> enabled() {
        return databaseClient.sql(ENABLED)
            .map(row -> row.get("enabled", Boolean.class))
            .one()
            .switchIfEmpty(Mono.error(() -> new IllegalStateException("No switch of the automation of the preheat")));
    }

    public Mono<Void> set(final boolean enabled) {
        return databaseClient.sql(SET)
            .bind("enabled", enabled)
            .fetch().rowsUpdated()
            .filter(rows -> rows > 0)
            .switchIfEmpty(Mono.error(() -> new IllegalStateException("No switch of the automation of the preheat")))
            .then();
    }
}
