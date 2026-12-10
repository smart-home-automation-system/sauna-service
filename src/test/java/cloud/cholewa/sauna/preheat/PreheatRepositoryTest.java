package cloud.cholewa.sauna.preheat;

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
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

//The table sauna_preheat as the migrations of the service create it (V5, HAS-595), in a PostgreSQL in Docker. Without a
//Docker the test fails
@DataR2dbcTest
@Testcontainers
@ActiveProfiles("test")
@Import({PreheatRepository.class, PreheatRepositoryTest.HouseClock.class})
class PreheatRepositoryTest {

    private static final ZoneId HOUSE = ZoneId.of("Europe/Warsaw");
    //19:00 in Warsaw
    private static final Instant EVENING = Instant.parse("2026-12-10T18:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private PreheatRepository sut;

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
        databaseClient.sql("DELETE FROM sauna_preheat").then().as(StepVerifier::create).verifyComplete();
    }

    @Test
    void should_insert_a_preheat_with_its_id_and_read_it_back_as_open() {
        final Preheat stored = sut.insert(new Preheat(null, EVENING, PreheatReason.MANUAL, "Krzysztof")).block();

        assertThat(stored).isNotNull();
        assertThat(stored.id()).isNotNull();
        sut.open().as(StepVerifier::create).expectNext(stored).verifyComplete();
        databaseClient.sql("SELECT started_at FROM sauna_preheat").map(row -> row.get("started_at", LocalDateTime.class))
            .one().as(StepVerifier::create).expectNext(LocalDateTime.of(2026, 12, 10, 19, 0)).verifyComplete();
    }

    //a preheat of a session has no member
    @Test
    void should_store_a_preheat_of_a_session_without_a_member() {
        final Preheat stored = sut.insert(new Preheat(null, EVENING, PreheatReason.SESSION, null)).block();

        sut.open().as(StepVerifier::create).expectNext(stored).verifyComplete();
    }

    @Test
    void should_end_the_open_preheat() {
        final Preheat stored = sut.insert(new Preheat(null, EVENING, PreheatReason.MANUAL, "Krzysztof")).block();

        sut.end(stored, EVENING.plusSeconds(7200), PreheatEnd.TIMEOUT).as(StepVerifier::create).verifyComplete();

        sut.open().as(StepVerifier::create).verifyComplete();
        databaseClient.sql("SELECT ended_at, ended_by FROM sauna_preheat")
            .map(row -> row.get("ended_by", String.class) + " " + row.get("ended_at", LocalDateTime.class))
            .one().as(StepVerifier::create).expectNext("timeout 2026-12-10T21:00").verifyComplete();
    }

    //an end of a preheat already ended, or gone, is a failed store
    @Test
    void should_fail_the_end_of_a_preheat_that_is_not_open() {
        final Preheat stored = sut.insert(new Preheat(null, EVENING, PreheatReason.MANUAL, "Krzysztof")).block();
        sut.end(stored, EVENING.plusSeconds(60), PreheatEnd.MANUAL).block();

        sut.end(stored, EVENING.plusSeconds(120), PreheatEnd.MANUAL).as(StepVerifier::create)
            .expectError(IllegalStateException.class).verify();
    }

    @Test
    void should_refuse_a_second_open_preheat() {
        sut.insert(new Preheat(null, EVENING, PreheatReason.MANUAL, "Krzysztof")).block();

        sut.insert(new Preheat(null, EVENING.plusSeconds(60), PreheatReason.SESSION, null)).as(StepVerifier::create)
            .expectError(DataIntegrityViolationException.class).verify();
    }

    @TestConfiguration
    static class HouseClock {

        @Bean
        Clock clock() {
            return Clock.fixed(EVENING, HOUSE);
        }
    }
}
