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
//taking every command - the colours of the cabin light from the start to the end, each band once, no flip of the door dips
class LightsReplayTest {

    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("HH:mm");
    private static final long CABIN = 127;

    //the values of application.yaml
    private final SessionRules sessions = new SessionRules(new SessionProperties(
        new BigDecimal("3"), Duration.ofMinutes(10), new BigDecimal("65"), new BigDecimal("62"), Duration.ofMinutes(10),
        Duration.ofMinutes(90), Duration.ofMinutes(20), new BigDecimal("50"), Duration.ofMinutes(45)));
    private final LightRules lights = new LightRules(new LightsProperties(CABIN, 128, 1, 100, new BigDecimal("40"),
        new BigDecimal("90"), new BigDecimal("2.5"), Duration.ofMinutes(20), true));

    //white while the fire is lit, then the hues as the cabin heats - the heating-service fixture is a reading a minute,
    //so a band settles within two minutes; the swings of 20:08-20:42 are the cabin itself (the door and the stove),
    //each held at least two readings; the colour sent again every 20 min at the top; off at the end by cooling
    @Test
    void should_colour_the_evening_of_7_12() {
        final List<String> events = replay(RecordedCabin.between(LocalDateTime.of(2026, 12, 7, 18, 0),
            LocalDateTime.of(2026, 12, 8, 3, 0)));

        assertThat(events).containsExactly(
            "session -1 19:22 2.31",
            "band 2 19:38 46.44",
            "band 9 19:44 64.25",
            "band 12 19:53 70.38",
            "band 13 19:54 74.62",
            "band 15 19:57 79.00",
            "band 16 19:59 80.81",
            "band 17 20:05 82.75",
            "band 16 20:08 82.19",
            "band 17 20:14 82.56",
            "band 15 20:24 79.94",
            "band 20 20:31 92.25",
            "band 17 20:40 84.62",
            "band 20 20:42 95.50",
            "resend 20 21:02 98.94",
            "resend 20 21:23 101.38",
            "resend 20 21:43 94.31",
            "band 19 21:53 89.38",
            "band 18 21:58 87.00",
            "band 17 22:04 84.31",
            "band 16 22:09 81.94",
            "band 15 22:15 79.06",
            "band 14 22:20 76.94",
            "band 13 22:26 74.69",
            "band 12 22:32 71.62",
            "band 11 22:38 69.12",
            "band 10 22:44 66.81",
            "band 9 22:50 64.56",
            "band 8 22:57 61.94",
            "band 7 23:04 59.44",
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
