package cloud.cholewa.sauna.probe;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cloud.cholewa.commons.notification.NotificationPublisher;
import cloud.cholewa.sauna.MovableClock;
import cloud.cholewa.sauna.config.ProbeProperties;
import cloud.cholewa.sauna.history.TemperatureRecorder;
import cloud.cholewa.sauna.history.TemperatureSeries;
import cloud.cholewa.sauna.lights.SaunaLights;
import cloud.cholewa.sauna.session.SessionTracker;
import cloud.cholewa.shelly.http.ShellyGen1Client;
import cloud.cholewa.shelly.http.ShellyTimeouts;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

//The poll of the cabin probe (HAS-592) against a stubbed probe - a MockWebServer answering the /status of a Shelly 1
//with the add-on, never the device of the house - with the real client of shelly-client and the real silence monitor;
//the store is mocked (its rules: TemperatureRecorderTest) and so is the publisher
@ExtendWith(MockitoExtension.class)
class CabinProbeTest {

    private static final ShellyTimeouts TIMEOUTS = new ShellyTimeouts(Duration.ofSeconds(1), Duration.ofSeconds(1));
    //20:00 in Warsaw
    private static final Instant START = Instant.parse("2026-12-09T19:00:00Z");

    @Mock
    private TemperatureRecorder recorder;
    @Mock
    private SessionTracker sessions;
    @Mock
    private NotificationPublisher notificationPublisher;
    @Mock
    private SaunaLights lights;

    private final MovableClock clock = new MovableClock(START);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    private MockWebServer probe;
    private CabinProbe sut;

    @BeforeEach
    void setUp() throws IOException {
        probe = new MockWebServer();
        probe.start();
        final ProbeSilenceMonitor monitor = new ProbeSilenceMonitor(notificationPublisher, clock);
        sut = new CabinProbe(new ShellyGen1Client(WebClient.builder(), TIMEOUTS),
            new ProbeProperties(probe.getHostName() + ":" + probe.getPort()), recorder, sessions, monitor,
            lights, clock);
        lenient().when(sessions.observe(any())).thenReturn(Mono.empty());
        lenient().when(lights.observe(any())).thenReturn(Mono.empty());
        logs.start();
        ((Logger) LoggerFactory.getLogger(ProbeSilenceMonitor.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(ProbeSilenceMonitor.class)).detachAppender(logs);
        probe.close();
    }

    @Test
    void should_have_no_reading_before_the_first_read() {
        assertThat(sut.last()).isEmpty();
    }

    //sensor 0 of ext_temperature, to two decimals, with the time the service read it; handed to the history
    @Test
    void should_keep_and_store_the_temperature_of_the_add_on() throws InterruptedException {
        when(recorder.store(any(), any(), any())).thenReturn(Mono.empty());
        answers(64.125);

        sut.pass().as(StepVerifier::create).verifyComplete();

        final CabinReading expected = new CabinReading(new BigDecimal("64.13"), START);
        assertThat(sut.last()).contains(expected);
        verify(recorder).store(TemperatureSeries.CABIN, expected.celsius(), expected.at());
        verify(sessions).observe(expected);
        verify(lights).observe(expected);
        assertThat(probe.takeRequest().getUrl().encodedPath()).isEqualTo("/status");
    }

    //every reading (5 s) to the lights at once; to the history and the sessions the first one at least 30 s after the last
    //they got - their rules were built and validated on a reading every 30 s
    @Test
    void should_hand_the_history_and_the_sessions_a_reading_every_30_s_and_the_lights_every_one() {
        when(recorder.store(any(), any(), any())).thenReturn(Mono.empty());
        for (int pass = 0; pass < 7; pass++) {
            answers(60.0 + pass);
            sut.pass().as(StepVerifier::create).verifyComplete();
            clock.advance(Duration.ofSeconds(5));
        }

        verify(lights, times(7)).observe(any());
        verify(recorder).store(TemperatureSeries.CABIN, new BigDecimal("60.00"), START);
        verify(recorder).store(TemperatureSeries.CABIN, new BigDecimal("66.00"), START.plusSeconds(30));
        verify(sessions, times(2)).observe(any());
        assertThat(sut.last()).contains(new CabinReading(new BigDecimal("66.00"), START.plusSeconds(30)));
    }

    //the DS18B20 came loose: the device answers without a temperature, and the last reading holds
    @Test
    void should_keep_the_last_reading_when_the_add_on_has_no_temperature() {
        when(recorder.store(any(), any(), any())).thenReturn(Mono.empty());
        answers(21.5);
        sut.pass().as(StepVerifier::create).verifyComplete();
        clock.advance(Duration.ofSeconds(30));
        answersBody("{\"wifi_sta\":{\"connected\":true},\"ext_temperature\":{}}");

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(sut.last()).contains(new CabinReading(new BigDecimal("21.50"), START));
        assertThat(warnings()).containsExactly(
            "The cabin probe could not be read, the last reading holds: "
                + "cloud.cholewa.sauna.probe.ProbeReadException: no temperature of its add-on");
    }

    //what a DS18B20 never measures is no reading of the cabin
    @Test
    void should_refuse_a_temperature_outside_the_range_of_the_sensor() {
        answers(-127.0);

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(sut.last()).isEmpty();
        verifyNoInteractions(recorder, sessions, lights);
        assertThat(warnings()).singleElement().asString().endsWith("a temperature outside the range of a DS18B20");
    }

    @Test
    void should_take_the_bounds_of_the_range_of_the_sensor() {
        when(recorder.store(any(), any(), any())).thenReturn(Mono.empty());
        answers(125.0);

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(sut.last()).map(CabinReading::celsius).contains(new BigDecimal("125.00"));
    }

    //the DoD of HAS-592: the probe silent for 10 min - a failed read every 30 s - is one alert on the technical channel,
    //logged at WARN; the next failed pass tells nothing more, and the first read after it tells the return
    @Test
    void should_alert_once_when_the_probe_is_silent_for_ten_minutes_and_tell_its_return() {
        when(notificationPublisher.publishAlert(anyString())).thenReturn(Mono.empty());
        when(notificationPublisher.publishInfo(anyString())).thenReturn(Mono.empty());
        when(recorder.store(any(), any(), any())).thenReturn(Mono.empty());

        for (int pass = 0; pass < 20; pass++) {
            failingPass();
        }
        verifyNoInteractions(notificationPublisher);

        failingPass();
        failingPass();

        final ArgumentCaptor<String> alert = ArgumentCaptor.forClass(String.class);
        verify(notificationPublisher).publishAlert(alert.capture());
        assertThat(alert.getValue()).isEqualTo("The cabin probe of the sauna has not been read since 2026-12-09 20:00"
            + " (10 min). The temperature of the sauna is not known.");
        assertThat(warnings()).hasSize(2);
        assertThat(warnings().getFirst()).startsWith("The cabin probe could not be read, the last reading holds: "
            + "cloud.cholewa.shelly.http.ShellyCallException");
        assertThat(warnings().getLast())
            .isEqualTo("The silence of the cabin probe was told: silent since 2026-12-09 20:00 (10 min)");

        answers(18.0);
        sut.pass().as(StepVerifier::create).verifyComplete();

        verify(notificationPublisher).publishInfo("The cabin probe of the sauna is read again. It was silent from"
            + " 2026-12-09 20:00 to 2026-12-09 20:11 (11 min).");
        assertThat(sut.last()).map(CabinReading::celsius).contains(new BigDecimal("18.00"));
    }

    //a device that does not answer at all: the same silence as a 500
    @Test
    void should_count_a_device_that_does_not_answer_as_a_failed_read() {
        probe.close();

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(sut.last()).isEmpty();
        assertThat(warnings()).singleElement().asString().startsWith("The cabin probe could not be read");
        verify(notificationPublisher, never()).publishAlert(anyString());
    }

    private void failingPass() {
        probe.enqueue(new MockResponse.Builder().code(500).build());
        sut.pass().as(StepVerifier::create).verifyComplete();
        clock.advance(Duration.ofSeconds(30));
    }

    private void answers(final double celsius) {
        answersBody("{\"wifi_sta\":{\"connected\":true},\"ext_temperature\":{\"0\":{\"tC\":" + celsius + ",\"tF\":0}}}");
    }

    private void answersBody(final String body) {
        probe.enqueue(new MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build());
    }

    private List<String> warnings() {
        return logs.list.stream()
            .filter(event -> event.getLevel() == Level.WARN)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }
}
