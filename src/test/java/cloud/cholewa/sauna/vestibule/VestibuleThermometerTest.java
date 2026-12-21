package cloud.cholewa.sauna.vestibule;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cloud.cholewa.sauna.MovableClock;
import cloud.cholewa.sauna.config.VestibuleProperties;
import cloud.cholewa.sauna.history.TemperatureRecorder;
import cloud.cholewa.sauna.history.TemperatureSeries;
import cloud.cholewa.shelly.http.ShellyCallException;
import cloud.cholewa.shelly.http.ShellyRpcClient;
import cloud.cholewa.shelly.model.ShellyComponent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

//The thermometer of the vestibule (HAS-603): its temperature found among the components of its gateway by the address
//and the object, the time the gateway heard it, a reading taken once, a failed read that keeps the last one
@ExtendWith(MockitoExtension.class)
class VestibuleThermometerTest {

    private static final String GATEWAY = "192.0.2.44";
    private static final String SENSOR = "7c:c6:b6:80:0b:b4";
    //09:20:31 in Warsaw - the time the gateway heard the sensor
    private static final long HEARD = Instant.parse("2026-12-21T08:20:31Z").getEpochSecond();

    private final MovableClock clock = new MovableClock(Instant.parse("2026-12-21T08:21:00Z"));
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @Mock
    private ShellyRpcClient shellyRpcClient;
    @Mock
    private TemperatureRecorder recorder;

    private VestibuleThermometer sut;

    @BeforeEach
    void setUp() {
        sut = new VestibuleThermometer(shellyRpcClient, new VestibuleProperties(GATEWAY, SENSOR), recorder, clock);
        logs.start();
        ((Logger) LoggerFactory.getLogger(VestibuleThermometer.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(VestibuleThermometer.class)).detachAppender(logs);
    }

    //the gateway of today: three other devices, the sensor added in upper case, its battery and humidity beside the
    //temperature - only the temperature object of its address is the reading
    @Test
    void should_take_the_temperature_of_the_sensor_with_the_time_it_was_heard() {
        gatewayHolds(List.of(
            device("bthomedevice:203", SENSOR),
            sensor("bthomesensor:207", "7c:c6:b6:04:3c:d3", 0x45, 21.4, HEARD),
            sensor("bthomesensor:211", SENSOR, 0x01, 88, HEARD),
            sensor("bthomesensor:212", SENSOR, 0x2E, 63, HEARD),
            sensor("bthomesensor:213", "7C:C6:B6:80:0B:B4", 0x45, 9.9, HEARD)));
        when(recorder.store(any(), any(), any())).thenReturn(Mono.empty());

        sut.pass().as(StepVerifier::create).verifyComplete();

        final VestibuleReading expected = new VestibuleReading(new BigDecimal("9.90"), Instant.ofEpochSecond(HEARD));
        assertThat(sut.last()).contains(expected);
        verify(recorder).store(TemperatureSeries.VESTIBULE, expected.celsius(), expected.at());
    }

    //the gateway stamps every packet: a read that brings the same packet again is not a new reading
    @Test
    void should_take_a_reading_only_once() {
        gatewayHolds(List.of(sensor("bthomesensor:213", SENSOR, 0x45, 9.9, HEARD)));
        when(recorder.store(any(), any(), any())).thenReturn(Mono.empty());

        sut.pass().as(StepVerifier::create).verifyComplete();
        sut.pass().as(StepVerifier::create).verifyComplete();
        clock.advance(Duration.ofMinutes(1));
        gatewayHolds(List.of(sensor("bthomesensor:213", SENSOR, 0x45, 9.9, HEARD + 60)));
        sut.pass().as(StepVerifier::create).verifyComplete();

        verify(recorder).store(TemperatureSeries.VESTIBULE, new BigDecimal("9.90"), Instant.ofEpochSecond(HEARD));
        verify(recorder).store(TemperatureSeries.VESTIBULE, new BigDecimal("9.90"), Instant.ofEpochSecond(HEARD + 60));
        verifyNoMoreInteractions(recorder);
    }

    //a gateway whose clock runs ahead: the reading is never later than the read
    @Test
    void should_never_take_a_time_later_than_now() {
        gatewayHolds(List.of(sensor("bthomesensor:213", SENSOR, 0x45, 9.9, clock.instant().getEpochSecond() + 120)));
        when(recorder.store(any(), any(), any())).thenReturn(Mono.empty());

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(sut.last()).map(VestibuleReading::at).contains(clock.instant());
    }

    //the same packet of a gateway whose clock runs ahead, read a minute later, is still the same packet: not taken
    //again, so the reading goes stale when the sensor stops sending
    @Test
    void should_not_take_the_same_packet_again_when_the_gateway_clock_runs_ahead() {
        final Instant readAt = clock.instant();
        gatewayHolds(List.of(sensor("bthomesensor:213", SENSOR, 0x45, 9.9, readAt.getEpochSecond() + 120)));
        when(recorder.store(any(), any(), any())).thenReturn(Mono.empty());

        sut.pass().as(StepVerifier::create).verifyComplete();
        clock.advance(Duration.ofMinutes(1));
        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(sut.last()).map(VestibuleReading::at).contains(readAt);
        verify(recorder).store(TemperatureSeries.VESTIBULE, new BigDecimal("9.90"), readAt);
        verifyNoMoreInteractions(recorder);
    }

    //a sensor not heard since the gateway started holds no value; one not added holds no component - no reading, the
    //last one holds, and the first failure is a WARN
    @Test
    void should_keep_the_last_reading_when_the_gateway_holds_none() {
        gatewayHolds(List.of(sensor("bthomesensor:213", SENSOR, 0x45, 9.9, HEARD)));
        when(recorder.store(any(), any(), any())).thenReturn(Mono.empty());
        sut.pass().as(StepVerifier::create).verifyComplete();

        gatewayHolds(List.of(sensor("bthomesensor:213", SENSOR, 0x45, null, 0)));
        sut.pass().as(StepVerifier::create).verifyComplete();
        gatewayHolds(List.of());
        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(sut.last()).map(VestibuleReading::celsius).contains(new BigDecimal("9.90"));
        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.WARN)
            .extracting(ILoggingEvent::getFormattedMessage)
            .containsExactly("The thermometer of the vestibule could not be read from its gateway, the last reading "
                + "holds: cloud.cholewa.sauna.vestibule.VestibuleReadException: no temperature of the sensor on the "
                + "gateway");
    }

    //a gateway that does not answer fails nothing; its return is told once
    @Test
    void should_complete_when_the_gateway_does_not_answer_and_tell_its_return() {
        when(shellyRpcClient.dynamicComponents(GATEWAY))
            .thenReturn(Mono.error(new ShellyCallException("Shelly.GetComponents of 192.0.2.44: timeout")))
            .thenReturn(Mono.just(List.of(sensor("bthomesensor:213", SENSOR, 0x45, 9.9, HEARD))));
        when(recorder.store(any(), any(), any())).thenReturn(Mono.empty());

        sut.pass().as(StepVerifier::create).verifyComplete();
        assertThat(sut.last()).isEmpty();
        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.WARN).hasSize(1);
        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.INFO)
            .extracting(ILoggingEvent::getFormattedMessage)
            .containsExactly("The thermometer of the vestibule is read again");
    }

    //a value outside the range the table keeps is no reading
    @Test
    void should_refuse_a_temperature_outside_the_range() {
        gatewayHolds(List.of(sensor("bthomesensor:213", SENSOR, 0x45, 200, HEARD)));

        sut.pass().as(StepVerifier::create).verifyComplete();

        assertThat(sut.last()).isEmpty();
        verifyNoInteractions(recorder);
    }

    private void gatewayHolds(final List<ShellyComponent> components) {
        when(shellyRpcClient.dynamicComponents(GATEWAY)).thenReturn(Mono.just(components));
    }

    private static ShellyComponent device(final String key, final String address) {
        return new ShellyComponent().key(key)
            .config(Map.of("addr", address, "name", "SAUNA VESTIBULE THERMOMETER"))
            .status(Map.of("rssi", -75, "battery", 88));
    }

    private static ShellyComponent sensor(
        final String key,
        final String address,
        final int object,
        final Number value,
        final long heard
    ) {
        final Map<String, Object> status = new HashMap<>();
        status.put("value", value);
        status.put("last_updated_ts", heard);
        return new ShellyComponent().key(key)
            .config(Map.of("addr", address, "obj_id", object, "idx", 0))
            .status(status);
    }
}
