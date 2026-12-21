package cloud.cholewa.sauna.history;

/**
 * The temperatures the service keeps a history of, each in a table of its own of the same shape: the cabin (HAS-592,
 * V2 {@code cabin_temperature}) and the vestibule of the sauna building (HAS-603, V8 {@code vestibule_temperature}).
 * The statements are written out whole for each table - never built from a name - so every statement the repository
 * sends is a constant.
 */
public enum TemperatureSeries {

    CABIN("cabin",
        """
            INSERT INTO cabin_temperature (celsius, measured_at)
            VALUES (:celsius, :measuredAt)
            """,
        """
            DELETE FROM cabin_temperature
            WHERE measured_at < :before
            """,
        """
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
            """),

    VESTIBULE("vestibule",
        """
            INSERT INTO vestibule_temperature (celsius, measured_at)
            VALUES (:celsius, :measuredAt)
            """,
        """
            DELETE FROM vestibule_temperature
            WHERE measured_at < :before
            """,
        """
            SELECT TIMESTAMP 'epoch'
                       + floor(extract(epoch FROM measured_at) / :bucketSeconds) * :bucketSeconds * INTERVAL '1 second' AS at,
                   round(avg(celsius), 2) AS avg,
                   min(celsius) AS min,
                   max(celsius) AS max
            FROM vestibule_temperature
            WHERE measured_at >= :from
              AND measured_at < :to
            GROUP BY at
            ORDER BY at
            """);

    private final String place;
    private final String insert;
    private final String deleteOlderThan;
    private final String history;

    TemperatureSeries(final String place, final String insert, final String deleteOlderThan, final String history) {
        this.place = place;
        this.insert = insert;
        this.deleteOlderThan = deleteOlderThan;
        this.history = history;
    }

    //the place the temperature is of, for the logs
    public String place() {
        return place;
    }

    String insert() {
        return insert;
    }

    String deleteOlderThan() {
        return deleteOlderThan;
    }

    String history() {
        return history;
    }
}
