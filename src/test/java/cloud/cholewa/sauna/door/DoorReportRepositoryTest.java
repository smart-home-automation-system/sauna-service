package cloud.cholewa.sauna.door;

import cloud.cholewa.sauna.MovableClock;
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

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;

//The table sauna_door_event as the migrations of the service create it (V7, HAS-605), in a PostgreSQL in Docker. Without
//a Docker the test fails
@DataR2dbcTest
@Testcontainers
@ActiveProfiles("test")
@Import({DoorReportRepository.class, DoorReportRepositoryTest.HouseClock.class})
class DoorReportRepositoryTest {

    //21:18:08 in Warsaw
    private static final Instant EVENING = Instant.parse("2026-12-07T20:18:08Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private DoorReportRepository sut;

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
        databaseClient.sql("DELETE FROM sauna_door_event").then().as(StepVerifier::create).verifyComplete();
    }

    @Test
    void should_read_nothing_before_the_first_report() {
        sut.last().as(StepVerifier::create).verifyComplete();
    }

    //stored as the wall-clock time of the house, read back as the same instant
    @Test
    void should_read_back_the_last_report() {
        sut.save(new DoorReport(DoorState.OPEN, EVENING.minusSeconds(120))).as(StepVerifier::create).verifyComplete();
        sut.save(new DoorReport(DoorState.CLOSED, EVENING)).as(StepVerifier::create).verifyComplete();

        sut.last().as(StepVerifier::create)
            .expectNext(new DoorReport(DoorState.CLOSED, EVENING))
            .verifyComplete();
        databaseClient.sql("SELECT reported_at FROM sauna_door_event WHERE state = 'closed'")
            .map(row -> row.get("reported_at", LocalDateTime.class))
            .one()
            .as(StepVerifier::create)
            .expectNext(LocalDateTime.of(2026, 12, 7, 21, 18, 8))
            .verifyComplete();
    }

    @Test
    void should_refuse_a_state_other_than_open_or_closed() {
        databaseClient.sql("INSERT INTO sauna_door_event (reported_at, state) VALUES (now(), 'close')").then()
            .as(StepVerifier::create).expectError(DataIntegrityViolationException.class).verify();
    }

    @TestConfiguration
    static class HouseClock {

        @Bean
        Clock clock() {
            return new MovableClock(EVENING);
        }
    }
}
