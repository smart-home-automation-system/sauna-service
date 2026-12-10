package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.MovableClock;
import cloud.cholewa.sauna.api.model.SessionsReply;
import cloud.cholewa.sauna.api.model.StatisticsReply.Figures;
import cloud.cholewa.sauna.probe.CabinReading;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.r2dbc.test.autoconfigure.DataR2dbcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

//The table sauna_session as the migrations of the service create it (V1 to V3 - HAS-593, V4 - HAS-594), and what a
//start reads back of cabin_temperature, in a PostgreSQL in Docker. Without a Docker the test fails
@DataR2dbcTest
@Testcontainers
@ActiveProfiles("test")
@Import({SessionRepository.class, SessionRepositoryTest.HouseClock.class})
class SessionRepositoryTest {

    private static final ZoneId HOUSE = ZoneId.of("Europe/Warsaw");
    //19:00 in Warsaw
    private static final Instant EVENING = Instant.parse("2026-12-09T18:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private SessionRepository sut;

    @Autowired
    private DatabaseClient databaseClient;

    @DynamicPropertySource
    static void connectToTheContainer(final DynamicPropertyRegistry registry) {
        registry.add("spring.r2dbc.url", () -> "r2dbc:postgresql://%s:%d/%s".formatted(
            POSTGRES.getHost(), POSTGRES.getMappedPort(5432), POSTGRES.getDatabaseName()));
        registry.add("spring.r2dbc.username", POSTGRES::getUsername);
        registry.add("spring.r2dbc.password", POSTGRES::getPassword);
    }

    @BeforeAll
    static void migrate() {
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .load()
            .migrate();
    }

    @BeforeEach
    void forgetEverything() {
        databaseClient.sql("DELETE FROM sauna_session").then().as(StepVerifier::create).verifyComplete();
        databaseClient.sql("DELETE FROM cabin_temperature").then().as(StepVerifier::create).verifyComplete();
    }

    @Test
    void should_insert_a_started_session_with_its_id_and_read_it_back_as_open() {
        final SaunaSession started = started(0);

        final SaunaSession stored = save(started);

        assertThat(stored.id()).isNotNull();
        assertThat(stored).isEqualTo(started.withId(stored.id()));
        sut.open().as(StepVerifier::create).expectNext(stored).verifyComplete();
    }

    @Test
    void should_update_what_changed_after_the_start() {
        final SaunaSession stored = save(started(0));
        final SaunaSession ended = stored.withPeak(reading(30, "90.25")).readyAt(at(20)).endedAt(at(60), EndedBy.COOLED);

        sut.save(ended).as(StepVerifier::create).expectNext(ended).verifyComplete();

        sut.open().as(StepVerifier::create).verifyComplete();
        sut.startedWithin(local(-1), local(1)).as(StepVerifier::create)
            .expectNext(new SessionsReply.Session(LocalDateTime.of(2026, 12, 9, 19, 0), new BigDecimal("2.31"),
                LocalDateTime.of(2026, 12, 9, 19, 20), new BigDecimal("90.25"), LocalDateTime.of(2026, 12, 9, 19, 30),
                LocalDateTime.of(2026, 12, 9, 20, 0), "cooled"))
            .verifyComplete();
    }

    //HAS-594: what the household was told of a session, stored and read back
    @Test
    void should_store_and_read_back_what_the_household_was_told() {
        final SaunaSession told = save(started(0)).toldOf(Notice.STARTED).toldOf(Notice.STALLED);

        sut.save(told).as(StepVerifier::create).expectNext(told).verifyComplete();

        sut.open().as(StepVerifier::create)
            .assertNext(open -> assertThat(open.told()).containsExactlyInAnyOrder(Notice.STARTED, Notice.STALLED))
            .verifyComplete();
    }

    //a write of the session that does not carry a flag never clears it - a told message stays told
    @Test
    void should_never_clear_a_flag_of_a_message_told() {
        final SaunaSession stored = save(started(0));
        sut.save(stored.toldOf(Notice.STARTED)).as(StepVerifier::create).expectNextCount(1).verifyComplete();

        sut.save(stored.withPeak(reading(5, "30.00"))).as(StepVerifier::create).expectNextCount(1).verifyComplete();

        sut.open().as(StepVerifier::create)
            .assertNext(open -> assertThat(open.told()).containsExactly(Notice.STARTED))
            .verifyComplete();
    }

    //a row inserted without the flags (as by 0.3.0 while V4 is applied) is told nothing yet by the default
    @Test
    void should_insert_a_row_without_the_flags_as_told_nothing() {
        databaseClient.sql("""
                INSERT INTO sauna_session (started_at, start_temperature, peak_temperature, peak_at)
                VALUES (:at, 2, 3, :at)
                """)
            .bind("at", local(0))
            .then().as(StepVerifier::create)
            .verifyComplete();

        sut.open().as(StepVerifier::create)
            .assertNext(open -> assertThat(open.told()).isEmpty())
            .verifyComplete();
    }

    //a row that is gone is a failed store, never a stored one
    @Test
    void should_fail_to_update_a_session_that_is_not_stored() {
        sut.save(started(0).withId(4242L)).as(StepVerifier::create).verifyError(IllegalStateException.class);
    }

    //the partial unique index: never two open rows, whatever the service believes
    @Test
    void should_refuse_a_second_open_session() {
        save(started(0));

        sut.save(started(5)).as(StepVerifier::create).verifyError(DataIntegrityViolationException.class);
    }

    @Test
    void should_refuse_an_end_without_its_cause() {
        databaseClient.sql("""
                INSERT INTO sauna_session (started_at, start_temperature, peak_temperature, peak_at, ended_at)
                VALUES (now(), 2, 3, now(), now())
                """)
            .then().as(StepVerifier::create)
            .verifyError(DataIntegrityViolationException.class);
    }

    //the last end, not by cooling, the cabin not below the bound since
    @Test
    void should_read_the_session_that_may_be_reopened() {
        save(started(0).endedAt(at(30), EndedBy.COOLED));
        final SaunaSession byHand = save(started(60).endedAt(at(90), EndedBy.DASHBOARD));
        cabin(95, "55.00");

        sut.rearmable(new BigDecimal("50")).as(StepVerifier::create).expectNext(byHand).verifyComplete();
    }

    @Test
    void should_read_none_to_reopen_once_the_cabin_fell_below_the_bound() {
        save(started(0).endedAt(at(30), EndedBy.DASHBOARD));
        cabin(40, "49.94");

        sut.rearmable(new BigDecimal("50")).as(StepVerifier::create).verifyComplete();
    }

    @Test
    void should_read_none_to_reopen_after_an_end_by_cooling() {
        save(started(0).endedAt(at(30), EndedBy.DASHBOARD));
        save(started(60).endedAt(at(90), EndedBy.COOLED));

        sut.rearmable(new BigDecimal("50")).as(StepVerifier::create).verifyComplete();
    }

    //a rise is never measured from before an end
    @Test
    void should_read_back_the_stored_readings_since_a_time_and_after_the_last_end() {
        cabin(0, "20.00");
        cabin(10, "21.00");
        save(started(0).endedAt(at(12), EndedBy.DASHBOARD));
        cabin(12, "22.00");
        cabin(14, "23.00");

        sut.readingsSince(at(5)).collectList().as(StepVerifier::create)
            .assertNext(readings -> assertThat(readings).containsExactly(reading(14, "23.00")))
            .verifyComplete();
    }

    @Test
    void should_read_the_sessions_started_within_the_range_the_oldest_first() {
        save(started(120).endedAt(at(150), EndedBy.ABANDONED));
        save(started(0).endedAt(at(30), EndedBy.COOLED));
        save(started(200));

        sut.startedWithin(local(0), local(200)).map(SessionsReply.Session::startedAt).collectList()
            .as(StepVerifier::create)
            .assertNext(started -> assertThat(started).containsExactly(local(0), local(120)))
            .verifyComplete();
    }

    //an open session and one never ready count as sessions but not into the averages of their missing times
    @Test
    void should_compute_the_statistics_per_month_and_in_total() {
        save(started(-60 * 24 * 10).readyAt(at(-60 * 24 * 10 + 20)).withPeak(reading(-60 * 24 * 10 + 30, "80.00"))
            .endedAt(at(-60 * 24 * 10 + 60), EndedBy.COOLED));
        save(started(0).readyAt(at(30)).withPeak(reading(40, "100.00")).endedAt(at(120), EndedBy.DASHBOARD));
        save(started(200).withPeak(reading(210, "40.00")).endedAt(at(300), EndedBy.ABANDONED));
        save(started(400).withPeak(reading(410, "30.50")));

        sut.statistics().collectList().as(StepVerifier::create)
            .assertNext(rows -> assertThat(rows).containsExactly(
                new Figures("2026-11", 1, 1200L, 3600L, new BigDecimal("80.00"), new BigDecimal("80.00")),
                new Figures("2026-12", 3, 1800L, 6600L, new BigDecimal("56.83"), new BigDecimal("100.00")),
                new Figures(null, 4, 1500L, 5600L, new BigDecimal("62.63"), new BigDecimal("100.00"))))
            .verifyComplete();
    }

    @Test
    void should_compute_a_total_without_any_session() {
        sut.statistics().collectList().as(StepVerifier::create)
            .assertNext(rows -> assertThat(rows).containsExactly(new Figures(null, 0, null, null, null, null)))
            .verifyComplete();
    }

    private SaunaSession save(final SaunaSession session) {
        final SaunaSession[] stored = new SaunaSession[1];
        sut.save(session).as(StepVerifier::create).consumeNextWith(saved -> stored[0] = saved).verifyComplete();
        return stored[0];
    }

    private void cabin(final int minute, final String celsius) {
        databaseClient.sql("INSERT INTO cabin_temperature (celsius, measured_at) VALUES (:celsius, :at)")
            .bind("celsius", new BigDecimal(celsius))
            .bind("at", local(minute))
            .then().as(StepVerifier::create).verifyComplete();
    }

    private static SaunaSession started(final int minute) {
        return SaunaSession.started(reading(minute, "2.31"));
    }

    private static CabinReading reading(final int minute, final String celsius) {
        return new CabinReading(new BigDecimal(celsius), at(minute));
    }

    private static Instant at(final int minute) {
        return EVENING.plus(Duration.ofMinutes(minute));
    }

    private static LocalDateTime local(final int minute) {
        return LocalDateTime.ofInstant(at(minute), HOUSE);
    }

    @TestConfiguration
    static class HouseClock {

        @Bean
        Clock clock() {
            return new MovableClock(EVENING);
        }
    }
}
