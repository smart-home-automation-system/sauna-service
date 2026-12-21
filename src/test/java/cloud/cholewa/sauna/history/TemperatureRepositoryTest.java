package cloud.cholewa.sauna.history;

import cloud.cholewa.sauna.api.model.TemperatureHistoryReply.Point;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.r2dbc.test.autoconfigure.DataR2dbcTest;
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
import java.time.LocalDateTime;

import static cloud.cholewa.sauna.history.TemperatureSeries.CABIN;
import static cloud.cholewa.sauna.history.TemperatureSeries.VESTIBULE;
import static org.assertj.core.api.Assertions.assertThat;

//The tables cabin_temperature (V2 - HAS-592) and vestibule_temperature (V8 - HAS-603) as the migrations of the service
//create them, in a PostgreSQL in Docker - the setup of the repository tests of boiler-service. Without a Docker the test
//fails
@DataR2dbcTest
@Testcontainers
@ActiveProfiles("test")
@Import(TemperatureRepository.class)
class TemperatureRepositoryTest {

    private static final LocalDateTime EVENING = LocalDateTime.of(2026, 12, 9, 18, 0);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private TemperatureRepository sut;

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
    void forgetTheReadings() {
        databaseClient.sql("DELETE FROM cabin_temperature").then().as(StepVerifier::create).verifyComplete();
        databaseClient.sql("DELETE FROM vestibule_temperature").then().as(StepVerifier::create).verifyComplete();
    }

    @Test
    void should_insert_a_reading_with_its_time() {
        insert("64.13", EVENING.plusSeconds(15).plusNanos(123456000));

        databaseClient.sql("SELECT celsius, measured_at FROM cabin_temperature")
            .map(row -> row.get("celsius", BigDecimal.class) + " " + row.get("measured_at", LocalDateTime.class))
            .all()
            .as(StepVerifier::create)
            .expectNext("64.13 2026-12-09T18:00:15.123456")
            .verifyComplete();
    }

    //the range of a DS18B20, -55 to 125 C, kept by the table too
    @Test
    void should_refuse_a_temperature_outside_the_range_of_the_sensor() {
        sut.insert(CABIN, new BigDecimal("-127.00"), EVENING).as(StepVerifier::create)
            .verifyError(DataIntegrityViolationException.class);
        insert("-55.00", EVENING);
        insert("125.00", EVENING);
    }

    @Test
    void should_delete_only_the_rows_measured_before_the_bound() {
        insert("20.00", EVENING.minusDays(366));
        insert("21.00", EVENING.minusDays(365));
        insert("22.00", EVENING);

        sut.deleteOlderThan(CABIN, EVENING.minusDays(365)).as(StepVerifier::create).expectNext(1L).verifyComplete();

        databaseClient.sql("SELECT COUNT(*) AS rows FROM cabin_temperature")
            .map(row -> row.get("rows", Long.class))
            .one()
            .as(StepVerifier::create)
            .expectNext(2L)
            .verifyComplete();
    }

    //buckets of a minute on the clock of the house: min, max and the average to two decimals of the rows of [from, to);
    //a minute without a row has no point
    @Test
    void should_answer_the_buckets_of_the_range_that_hold_a_reading() {
        insert("60.00", EVENING.minusSeconds(1));
        insert("61.00", EVENING.plusSeconds(10));
        insert("61.50", EVENING.plusSeconds(40));
        insert("62.25", EVENING.plusSeconds(50));
        insert("64.00", EVENING.plusMinutes(3).plusSeconds(5));
        insert("70.00", EVENING.plusMinutes(4));

        sut.history(CABIN, EVENING, EVENING.plusMinutes(4), 60).collectList().as(StepVerifier::create)
            .assertNext(points -> assertThat(points).containsExactly(
                new Point(EVENING, new BigDecimal("61.58"), new BigDecimal("61.00"), new BigDecimal("62.25")),
                new Point(EVENING.plusMinutes(3), new BigDecimal("64.00"), new BigDecimal("64.00"),
                    new BigDecimal("64.00"))))
            .verifyComplete();
    }

    //a bucket starts on the clock of the house, whatever "from" is: a range from 18:07 in buckets of 5 min starts at 18:05
    @Test
    void should_align_a_bucket_to_the_clock_of_the_house() {
        insert("30.00", EVENING.plusMinutes(8));
        insert("40.00", EVENING.plusMinutes(11));

        sut.history(CABIN, EVENING.plusMinutes(7), EVENING.plusMinutes(20), 300).collectList().as(StepVerifier::create)
            .assertNext(points -> assertThat(points).extracting(Point::at)
                .containsExactly(EVENING.plusMinutes(5), EVENING.plusMinutes(10)))
            .verifyComplete();
    }

    //the vestibule (HAS-603): its own table, never mixed with the cabin - its insert, its delete and its history
    @Test
    void should_keep_the_vestibule_in_a_table_of_its_own() {
        insert("64.00", EVENING.plusSeconds(10));
        insert(VESTIBULE, "9.90", EVENING.minusDays(366));
        insert(VESTIBULE, "9.90", EVENING.plusSeconds(20));
        insert(VESTIBULE, "10.10", EVENING.plusSeconds(40));

        sut.deleteOlderThan(VESTIBULE, EVENING.minusDays(365)).as(StepVerifier::create).expectNext(1L).verifyComplete();

        sut.history(VESTIBULE, EVENING, EVENING.plusMinutes(1), 60).collectList().as(StepVerifier::create)
            .assertNext(points -> assertThat(points).containsExactly(
                new Point(EVENING, new BigDecimal("10.00"), new BigDecimal("9.90"), new BigDecimal("10.10"))))
            .verifyComplete();
        sut.history(CABIN, EVENING, EVENING.plusMinutes(1), 60).collectList().as(StepVerifier::create)
            .assertNext(points -> assertThat(points).extracting(Point::max).containsExactly(new BigDecimal("64.00")))
            .verifyComplete();
    }

    private void insert(final String celsius, final LocalDateTime at) {
        insert(CABIN, celsius, at);
    }

    private void insert(final TemperatureSeries series, final String celsius, final LocalDateTime at) {
        sut.insert(series, new BigDecimal(celsius), at).as(StepVerifier::create).verifyComplete();
    }
}
