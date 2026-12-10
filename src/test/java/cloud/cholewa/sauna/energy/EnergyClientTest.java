package cloud.cholewa.sauna.energy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

//HAS-596: the load shedding of energy-service - what it does not say is not known, never off
class EnergyClientTest {

    private final ListAppender<ILoggingEvent> clientLog = new ListAppender<>();
    private MockWebServer server;
    private EnergyClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        client = new EnergyClient(WebClient.builder().baseUrl("http://localhost:" + server.getPort()).build());
        clientLog.start();
        ((Logger) LoggerFactory.getLogger(EnergyClient.class)).addAppender(clientLog);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(EnergyClient.class)).detachAppender(clientLog);
        server.close();
    }

    @Test
    void should_read_the_load_shedding_of_the_status() throws InterruptedException {
        server.enqueue(json("""
            {"grid":{"present":true},"shedding":{"active":true,"since":"2026-12-10T19:00:00"}}
            """));

        client.shedding().as(StepVerifier::create).expectNext(new LoadShedding(true)).verifyComplete();

        assertThat(server.takeRequest().getUrl().encodedPath()).isEqualTo("/home/energy/status");
    }

    @Test
    void should_read_a_load_shedding_that_is_off() {
        server.enqueue(json("""
            {"shedding":{"active":false}}
            """));

        client.shedding().as(StepVerifier::create)
            .assertNext(shedding -> assertThat(shedding.knownOff()).isTrue())
            .verifyComplete();
    }

    //energy-service leaves the object out until it read it after a start
    @Test
    void should_take_a_status_without_the_load_shedding_as_not_known() {
        server.enqueue(json("{\"grid\":{\"present\":true}}"));

        client.shedding().as(StepVerifier::create).expectNext(LoadShedding.unknown()).verifyComplete();
    }

    @Test
    void should_take_an_empty_answer_as_not_known() {
        server.enqueue(new MockResponse.Builder().code(200).build());

        client.shedding().as(StepVerifier::create).expectNext(LoadShedding.unknown()).verifyComplete();
    }

    //what the failing service said goes to the log at WARN, the load shedding is not known
    @Test
    void should_take_a_failing_service_as_not_known_and_log_it() {
        server.enqueue(new MockResponse.Builder().code(503).build());

        client.shedding().as(StepVerifier::create).expectNext(LoadShedding.unknown()).verifyComplete();

        assertThat(clientLog.list).extracting(ILoggingEvent::getLevel).contains(Level.WARN);
        assertThat(clientLog.list).extracting(ILoggingEvent::getFormattedMessage)
            .anyMatch(message -> message.startsWith("energy-service answered 503"));
    }

    private static MockResponse json(final String body) {
        return new MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build();
    }
}
