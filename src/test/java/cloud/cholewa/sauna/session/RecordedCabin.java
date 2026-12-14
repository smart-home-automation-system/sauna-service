package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.probe.CabinReading;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

//The cabin of the sauna as heating-service stored it from 2026-11-02 to 2026-12-09 (sessions/cabin-...csv): the
//Shelly 1 with the add-on read every minute and a row stored on a change. Replayed as the poll saw it - every row, then
//its value again every minute until the next row - in the zone of the house. Beside it the reports of the entrance
//door on the evening of 7.12 as the Shelly cloud logged them (sessions/door-2026-12-07.csv, HAS-605). And the starts of
//the sessions of 10.12, 11.12 and 13.12 as sauna-service stored them (sessions/cabin-2026-12-10-to-12-13.csv, HAS-602):
//the probe read every 30 s, replayed the same way every 30 s
final class RecordedCabin {

    static final ZoneId HOUSE = ZoneId.of("Europe/Warsaw");

    private static final String FIXTURE = "/sessions/cabin-2026-11-02-to-12-09.csv";
    private static final String DOOR = "/sessions/door-2026-12-07.csv";
    private static final String STORED = "/sessions/cabin-2026-12-10-to-12-13.csv";
    private static final Duration POLL = Duration.ofMinutes(1);
    private static final Duration PROBE_POLL = Duration.ofSeconds(30);

    private RecordedCabin() {
    }

    //the readings of [from, to), wall-clock time of the house
    static List<CabinReading> between(final LocalDateTime from, final LocalDateTime to) {
        final Instant start = from.atZone(HOUSE).toInstant();
        final Instant end = to.atZone(HOUSE).toInstant();
        return polled(FIXTURE, POLL).stream()
            .filter(reading -> !reading.at().isBefore(start) && reading.at().isBefore(end))
            .toList();
    }

    static List<CabinReading> all() {
        return polled(FIXTURE, POLL);
    }

    //the starts of the sessions of 10.12, 11.12 and 13.12 as the service polled them
    static List<CabinReading> stored() {
        return polled(STORED, PROBE_POLL);
    }

    //the times of the reports of the door on 7.12, the oldest first
    static List<Instant> door() {
        return lines(DOOR).stream()
            .filter(line -> !line.startsWith("reported_at"))
            .map(line -> LocalDateTime.parse(line.split(",")[0]).atZone(HOUSE).toInstant())
            .toList();
    }

    private static List<CabinReading> polled(final String fixture, final Duration poll) {
        final List<CabinReading> rows = rows(fixture);
        final List<CabinReading> polled = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            final CabinReading row = rows.get(i);
            final Instant next = i + 1 < rows.size() ? rows.get(i + 1).at() : row.at().plusSeconds(1);
            for (Instant at = row.at(); at.isBefore(next); at = at.plus(poll)) {
                polled.add(new CabinReading(row.celsius(), at));
            }
        }
        return polled;
    }

    private static List<CabinReading> rows(final String fixture) {
        return lines(fixture).stream()
            .filter(line -> !line.startsWith("measured_at"))
            .map(RecordedCabin::reading)
            .toList();
    }

    //the lines of a fixture without its comments
    private static List<String> lines(final String fixture) {
        try (InputStream stream = Objects.requireNonNull(RecordedCabin.class.getResourceAsStream(fixture));
             BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            return reader.lines()
                .filter(line -> !line.startsWith("#"))
                .toList();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static CabinReading reading(final String line) {
        final String[] fields = line.split(",");
        return new CabinReading(new BigDecimal(fields[1]), LocalDateTime.parse(fields[0]).atZone(HOUSE).toInstant());
    }
}
