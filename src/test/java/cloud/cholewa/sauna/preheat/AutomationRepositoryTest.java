package cloud.cholewa.sauna.preheat;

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

//The switch of the automation of the preheat as the migrations of the service create it (V6, HAS-596), in a PostgreSQL
//in Docker. Without a Docker the test fails
@DataR2dbcTest
@Testcontainers
@ActiveProfiles("test")
@Import(AutomationRepository.class)
class AutomationRepositoryTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private AutomationRepository sut;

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
    void switchedOnAsMigrated() {
        databaseClient.sql("UPDATE sauna_preheat_automation SET enabled = TRUE").then().as(StepVerifier::create)
            .verifyComplete();
    }

    //on by default: the property of the manifest keeps it from sending
    @Test
    void should_read_the_switch_on_as_migrated() {
        sut.enabled().as(StepVerifier::create).expectNext(true).verifyComplete();
    }

    @Test
    void should_store_the_switch() {
        sut.set(false).as(StepVerifier::create).verifyComplete();

        sut.enabled().as(StepVerifier::create).expectNext(false).verifyComplete();
    }

    @Test
    void should_refuse_a_second_row() {
        databaseClient.sql("INSERT INTO sauna_preheat_automation (id, enabled) VALUES (2, FALSE)").then()
            .as(StepVerifier::create).expectError(DataIntegrityViolationException.class).verify();
    }
}
