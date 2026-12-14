package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.config.LightsProperties;
import cloud.cholewa.sauna.config.SessionProperties;
import cloud.cholewa.sauna.lights.LightCommand;
import cloud.cholewa.sauna.lights.LightDecision;
import cloud.cholewa.sauna.lights.LightMemory;
import cloud.cholewa.sauna.lights.LightMemory.Sent;
import cloud.cholewa.sauna.lights.LightRules;
import cloud.cholewa.sauna.lights.LightSituation;
import cloud.cholewa.sauna.probe.CabinReading;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static cloud.cholewa.sauna.session.RecordedCabin.HOUSE;
import static org.assertj.core.api.Assertions.assertThat;

//HAS-606: the evening of 7.12 as it was recorded, replayed through the rules of the sessions and of the lights, light-service
//taking every command - the colours of the cabin light from the start to the end, every reading at once past the
//hysteresis of 0.5 C (owner, 2026-12-14)
class LightsReplayTest {

    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("HH:mm");
    private static final long CABIN = 127;

    //the values of application.yaml
    private final SessionRules sessions = new SessionRules(new SessionProperties(
        new BigDecimal("3"), Duration.ofMinutes(10), new BigDecimal("65"), new BigDecimal("62"), Duration.ofMinutes(10),
        Duration.ofMinutes(90), Duration.ofMinutes(20), new BigDecimal("50"), Duration.ofMinutes(45)));
    private final LightRules lights = new LightRules(new LightsProperties(CABIN, 128, 1, 100, new BigDecimal("40"),
        new BigDecimal("80"), new BigDecimal("1"), new BigDecimal("0.5"), Duration.ofMinutes(20), true));

    //white while the fire is lit, then the hues as the cabin heats - the heating-service fixture is a reading a minute,
    //so at 3 C a minute a hue of three; the dips of 19:48 and 20:17-20:25 are the cabin itself (the door and the stove),
    //followed down and back; red from 80 C sent again every 20 min; down the hues while it cools; off at the end by
    //cooling
    @Test
    void should_colour_the_evening_of_7_12() {
        final List<String> events = replay(RecordedCabin.between(LocalDateTime.of(2026, 12, 7, 18, 0),
            LocalDateTime.of(2026, 12, 8, 3, 0)));

        assertThat(events).containsExactly(
            "session -1 19:22 2.31",
            "band 3 19:36 43.31",
            "band 6 19:37 46.44",
            "band 9 19:38 49.50",
            "band 12 19:39 52.62",
            "band 15 19:40 55.62",
            "band 18 19:41 58.56",
            "band 21 19:42 61.50",
            "band 24 19:43 64.25",
            "band 26 19:44 66.75",
            "band 29 19:45 69.12",
            "band 31 19:46 71.12",
            "band 33 19:47 73.12",
            "band 27 19:48 67.12",
            "band 23 19:49 63.00",
            "band 25 19:50 65.12",
            "band 28 19:51 68.06",
            "band 30 19:52 70.38",
            "band 32 19:53 72.62",
            "band 34 19:54 74.62",
            "band 36 19:55 76.50",
            "band 37 19:56 77.94",
            "band 39 19:57 79.00",
            "band 40 19:59 80.81",
            "band 30 20:17 70.25",
            "band 25 20:18 65.44",
            "band 22 20:19 62.88",
            "band 27 20:20 67.06",
            "band 31 20:21 71.94",
            "band 36 20:22 76.19",
            "band 39 20:23 79.94",
            "band 40 20:24 80.69",
            "band 36 20:25 76.44",
            "band 39 20:26 79.75",
            "band 40 20:27 82.62",
            "resend 40 20:47 94.12",
            "resend 40 21:08 105.88",
            "resend 40 21:28 101.12",
            "resend 40 21:48 92.31",
            "resend 40 22:08 82.44",
            "band 39 22:15 79.06",
            "band 38 22:17 78.31",
            "band 37 22:19 77.44",
            "band 36 22:21 76.44",
            "band 35 22:24 75.19",
            "band 34 22:26 74.31",
            "band 33 22:28 73.38",
            "band 32 22:31 72.00",
            "band 31 22:33 71.25",
            "band 30 22:35 70.38",
            "band 29 22:38 69.12",
            "band 28 22:40 68.25",
            "band 27 22:43 67.19",
            "band 26 22:45 66.44",
            "band 25 22:48 65.19",
            "band 24 22:51 64.06",
            "band 23 22:53 63.44",
            "band 22 22:56 62.31",
            "band 21 22:59 61.19",
            "band 20 23:02 60.19",
            "band 19 23:04 59.44",
            "off 23:07 58.56");
    }

    private List<String> replay(final List<CabinReading> readings) {
        final List<String> events = new ArrayList<>();
        Tracking tracking = Tracking.IDLE;
        LightMemory memory = LightMemory.initial();
        for (final CabinReading reading : readings) {
            tracking = sessions.next(tracking, reading).next();
            memory = lights.read(memory, reading);
            final LightDecision decision = lights.pass(memory,
                new LightSituation(true, tracking.open(), Map.of(), reading.at()));
            memory = decision.next();
            for (final LightCommand command : decision.commands()) {
                if (command.light() == CABIN) {
                    events.add(text(command, reading));
                }
                if (!command.switchesOff()) {
                    memory = memory.sentTo(command.light(), new Sent(reading.at(), command.band()));
                }
            }
        }
        return events;
    }

    private static String text(final LightCommand command, final CabinReading reading) {
        final String what = command.switchesOff() ? "off" : command.reason().name().toLowerCase(Locale.ROOT) + " " + command.band();
        return what + " " + MINUTE.format(reading.at().atZone(HOUSE)) + " " + reading.celsius();
    }
}
