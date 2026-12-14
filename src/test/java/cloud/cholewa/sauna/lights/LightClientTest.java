package cloud.cholewa.sauna.lights;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cloud.cholewa.sauna.MovableClock;
import cloud.cholewa.sauna.lights.LightCommand.Reason;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

import java.io.IOException;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

//HAS-606: the lights of the sauna through light-service - what it does not say is not known, never off; the commands
//under the source sauna
class LightClientTest {

    private final ListAppender<ILoggingEvent> clientLog = new ListAppender<>();
    private MockWebServer server;
    private LightClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        client = new LightClient(WebClient.builder().baseUrl("http://localhost:" + server.getPort()).build(),
            new MovableClock(Instant.parse("2026-12-14T12:00:00Z")));
        clientLog.start();
        ((Logger) LoggerFactory.getLogger(LightClient.class)).addAppender(clientLog);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(LightClient.class)).detachAppender(clientLog);
        server.close();
    }

    //as light-service answered for 127 on 2026-12-14 - its wall-clock time of the house
    @Test
    void should_read_a_light() throws InterruptedException {
        server.enqueue(json("""
            {"id":127,"name":"Main","room":"sauna","vendor":"shelly","kind":"rgbw","on":false,"brightness":1,
            "color":{"rgb":[255,0,0],"white":82},"changedAt":"2026-12-13T17:39:29.016225","source":"dashboard",
            "reachable":true}
            """));

        client.read(127).as(StepVerifier::create)
            .expectNext(new LightReading(false, "dashboard", Instant.parse("2026-12-13T16:39:29.016225Z")))
            .verifyComplete();

        assertThat(server.takeRequest().getUrl().encodedPath()).isEqualTo("/home/light/127");
    }

    //a light not reported since the start of light-service has no on
    @Test
    void should_take_what_light_service_leaves_out_as_not_known() {
        server.enqueue(json("{\"id\":127,\"name\":\"Main\"}"));

        client.read(127).as(StepVerifier::create).expectNext(LightReading.unknown()).verifyComplete();
    }

    @Test
    void should_take_a_failed_read_as_not_known_at_warn() {
        server.enqueue(json("{\"code\":\"REGISTRY_UNAVAILABLE\",\"errors\":[\"registry\"]}").newBuilder().code(502)
            .build());

        client.read(127).as(StepVerifier::create).expectNext(LightReading.unknown()).verifyComplete();

        //once
        assertThat(clientLog.list).filteredOn(event -> event.getLevel() == Level.WARN)
            .singleElement()
            .satisfies(event -> assertThat(event.getFormattedMessage()).contains("answered 502"));
    }

    @Test
    void should_send_a_colour_under_the_source_sauna() throws InterruptedException {
        server.enqueue(new MockResponse.Builder().code(202).build());

        client.send(new LightCommand(128, LightColor.of(0, 255, 0, 100), 10, Reason.BAND))
            .as(StepVerifier::create).verifyComplete();

        final RecordedRequest request = server.takeRequest();
        assertThat(request.getMethod()).isEqualTo("POST");
        assertThat(request.getUrl().encodedPath()).isEqualTo("/home/light/128/color");
        assertThat(request.getUrl().queryParameter("source")).isEqualTo("sauna");
        assertThat(request.getBody().utf8()).isEqualTo("{\"rgb\":[0,255,0],\"white\":0,\"brightness\":100}");
    }

    @Test
    void should_switch_a_light_off_under_the_source_sauna() throws InterruptedException {
        server.enqueue(new MockResponse.Builder().code(202).build());

        client.send(LightCommand.off(127)).as(StepVerifier::create).verifyComplete();

        final RecordedRequest request = server.takeRequest();
        assertThat(request.getMethod()).isEqualTo("POST");
        assertThat(request.getUrl().encodedPath()).isEqualTo("/home/light/127");
        assertThat(request.getUrl().queryParameter("turn")).isEqualTo("off");
        assertThat(request.getUrl().queryParameter("source")).isEqualTo("sauna");
    }

    @Test
    void should_fail_a_refused_command() {
        server.enqueue(json("{\"code\":\"DEVICE_FAILED\",\"errors\":[\"device\"]}").newBuilder().code(502).build());

        client.send(LightCommand.off(127)).as(StepVerifier::create)
            .verifyErrorMessage("light-service answered 502");
    }

    private static MockResponse json(final String body) {
        return new MockResponse.Builder()
            .code(200)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build();
    }
}
