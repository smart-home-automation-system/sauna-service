package cloud.cholewa.sauna.lights;

import cloud.cholewa.sauna.config.LightsProperties;
import cloud.cholewa.sauna.lights.LightCommand.Reason;
import cloud.cholewa.sauna.lights.LightMemory.Sent;
import cloud.cholewa.sauna.probe.CabinReading;
import cloud.cholewa.sauna.session.EndedBy;
import cloud.cholewa.sauna.session.SaunaSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

//HAS-606: the look agreed with the owner on 2026-12-14 - white below 40 C, the 41 hues of the "aurora" every 1 C from
//blue to red at 80 C, every reading at once past a hysteresis of 0.5 C, kept on while a session lasts, off at its end, a
//light switched off by hand left off until the door
class LightRulesTest {

    private static final long CABIN = 127;
    private static final long VESTIBULE = 128;
    private static final Instant START = Instant.parse("2026-12-14T17:00:00Z");
    private static final SaunaSession SESSION = new SaunaSession(1L, START, new BigDecimal("4.0"), null,
        new BigDecimal("4.0"), START, null, null);

    //the values of application.yaml
    private final LightRules rules = new LightRules(new LightsProperties(CABIN, VESTIBULE, 1, 100, new BigDecimal("40"),
        new BigDecimal("80"), new BigDecimal("1"), new BigDecimal("0.5"), Duration.ofMinutes(20), true));

    @ParameterizedTest
    @CsvSource({"2.19, -1", "39.99, -1", "40.00, 0", "40.99, 0", "41.00, 1", "64.99, 24", "65.00, 25", "70.00, 30",
        "79.99, 39", "80.00, 40", "110.56, 40"})
    void should_read_the_band_of_the_cabin(final String celsius, final int band) {
        assertThat(rules.bandOf(new BigDecimal(celsius))).isEqualTo(band);
    }

    //the table agreed with the owner: blue at 40 C, cyan at 50 C, green at 60 C, yellow at 70 C, red from 80 C - every
    //hue its own
    @Test
    void should_colour_the_vestibule_with_the_41_hues_of_the_aurora() {
        final List<String> hues = new ArrayList<>();
        for (int band = 0; band <= rules.last(); band++) {
            hues.add(rules.colorOf(VESTIBULE, band).rgbText());
        }

        assertThat(hues).hasSize(41).doesNotHaveDuplicates();
        assertThat(List.of(hues.get(0), hues.get(5), hues.get(10), hues.get(15), hues.get(20), hues.get(25), hues.get(30),
            hues.get(35), hues.get(40)))
            .containsExactly("0/0/255", "0/128/255", "0/255/255", "0/255/128", "0/255/0", "128/255/0", "255/255/0",
                "255/128/0", "255/0/0");
        assertThat(rules.colorOf(VESTIBULE, 20)).isEqualTo(new LightColor(List.of(0, 255, 0), 0, 100));
    }

    @Test
    void should_dim_a_hue_in_the_cabin_only() {
        assertThat(rules.colorOf(CABIN, 20)).isEqualTo(new LightColor(List.of(0, 255, 0), 0, 1));
    }

    //255/255/255 in both (owner, 2026-12-14), the white channel 0 - both strips are plain RGB
    @Test
    void should_light_white_at_full_below_the_hues() {
        assertThat(rules.colorOf(CABIN, LightRules.WHITE)).isEqualTo(new LightColor(List.of(255, 255, 255), 0, 100));
        assertThat(rules.colorOf(VESTIBULE, LightRules.WHITE))
            .isEqualTo(new LightColor(List.of(255, 255, 255), 0, 100));
    }

    //every reading at once: the heating of 14.12, 4 C a minute - each hue it reaches is shown
    @Test
    void should_take_a_new_band_at_once() {
        LightMemory memory = rules.read(LightMemory.initial(), reading("64.0", 0));
        assertThat(memory.band()).isEqualTo(24);

        memory = rules.read(memory, reading("65.5", 5));
        assertThat(memory.band()).isEqualTo(25);

        memory = rules.read(memory, reading("67.9", 10));
        assertThat(memory.band()).isEqualTo(27);
    }

    //a cabin standing at an edge: the band shown holds until the reading is 0.5 C past it
    @ParameterizedTest
    @CsvSource({"65.49, 24", "65.50, 25", "63.51, 24", "63.49, 23"})
    void should_keep_the_band_within_the_hysteresis_of_its_edges(final String celsius, final int band) {
        final LightMemory memory = rules.read(rules.read(LightMemory.initial(), reading("64.5", 0)),
            reading(celsius, 5));

        assertThat(memory.band()).isEqualTo(band);
    }

    @ParameterizedTest
    @CsvSource({"40.49, -1", "40.50, 0"})
    void should_leave_white_past_the_hysteresis(final String celsius, final int band) {
        final LightMemory memory = rules.read(rules.read(LightMemory.initial(), reading("39.0", 0)),
            reading(celsius, 5));

        assertThat(memory.band()).isEqualTo(band);
    }

    @ParameterizedTest
    @CsvSource({"79.51, 40", "79.49, 39", "110.0, 40"})
    void should_leave_red_below_the_hysteresis_only(final String celsius, final int band) {
        final LightMemory memory = rules.read(rules.read(LightMemory.initial(), reading("95.0", 0)),
            reading(celsius, 5));

        assertThat(memory.band()).isEqualTo(band);
    }

    //the dip of 14.12 at 20:13 (91 C to 68 C in 4 min): the colours go down with the cabin and back
    @Test
    void should_follow_a_dip_of_the_cabin() {
        LightMemory memory = rules.read(LightMemory.initial(), reading("91.0", 0));
        memory = rules.read(memory, reading("75.2", 5));
        assertThat(memory.band()).isEqualTo(35);

        memory = rules.read(memory, reading("68.0", 10));
        assertThat(memory.band()).isEqualTo(28);

        memory = rules.read(memory, reading("90.0", 15));
        assertThat(memory.band()).isEqualTo(40);
    }

    //the probe silent: the pass sees the same last reading, it is counted once
    @Test
    void should_count_one_reading_once() {
        final CabinReading reading = reading("65.5", 30);
        LightMemory memory = rules.read(LightMemory.initial(), reading("64.0", 0));
        memory = rules.read(memory, reading);
        final LightMemory again = rules.read(memory, reading);

        assertThat(again).isSameAs(memory);
    }

    @Test
    void should_wait_while_the_sessions_are_not_known() {
        final LightMemory memory = known(10);

        final LightDecision decision = rules.pass(memory, new LightSituation(false, null, Map.of(), START));

        assertThat(decision.commands()).isEmpty();
        assertThat(decision.next()).isEqualTo(memory);
    }

    @Test
    void should_do_nothing_while_idle() {
        assertThat(rules.pass(known(10), idle(START)).commands()).isEmpty();
    }

    @Test
    void should_light_both_lights_at_the_start_of_a_session() {
        final LightDecision decision = rules.pass(known(LightRules.WHITE), open(START));

        assertThat(decision.commands()).containsExactly(
            new LightCommand(CABIN, rules.colorOf(CABIN, LightRules.WHITE), LightRules.WHITE, Reason.SESSION),
            new LightCommand(VESTIBULE, rules.colorOf(VESTIBULE, LightRules.WHITE), LightRules.WHITE, Reason.SESSION));
        assertThat(decision.next().episode()).isEqualTo(START);
    }

    @Test
    void should_wait_for_the_first_reading_of_a_session() {
        assertThat(rules.pass(LightMemory.initial(), open(START)).commands()).isEmpty();
    }

    @Test
    void should_send_nothing_again_while_the_band_holds() {
        final LightMemory memory = sent(known(10), 10, START);

        assertThat(rules.pass(memory, open(START.plus(Duration.ofMinutes(19)))).commands()).isEmpty();
    }

    @Test
    void should_send_the_colour_again_before_the_auto_off_runs_out() {
        final LightMemory memory = sent(known(10), 10, START);

        assertThat(rules.pass(memory, open(START.plus(Duration.ofMinutes(20)))).commands())
            .extracting(LightCommand::reason)
            .containsExactly(Reason.RESEND, Reason.RESEND);
    }

    @Test
    void should_follow_a_new_band() {
        final LightMemory memory = sent(known(11), 10, START);

        assertThat(rules.pass(memory, open(START.plusSeconds(60))).commands())
            .containsExactly(
                new LightCommand(CABIN, rules.colorOf(CABIN, 11), 11, Reason.BAND),
                new LightCommand(VESTIBULE, rules.colorOf(VESTIBULE, 11), 11, Reason.BAND));
    }

    //a person switched the cabin off: never a session's end, the vestibule goes on
    @Test
    void should_leave_a_light_switched_off_by_somebody_off() {
        final LightMemory memory = sent(known(11), 10, START);
        final Instant now = START.plusSeconds(120);

        final LightDecision decision = rules.pass(memory, open(now, Map.of(
            CABIN, new LightReading(false, "dashboard", START.plusSeconds(60)),
            VESTIBULE, new LightReading(true, "sauna", START))));

        assertThat(decision.commands()).extracting(LightCommand::light).containsExactly(VESTIBULE);
        assertThat(decision.next().held()).containsExactly(CABIN);
        assertThat(rules.pass(decision.next(), open(now.plus(Duration.ofMinutes(30)))).commands())
            .extracting(LightCommand::light)
            .containsExactly(VESTIBULE);
    }

    //switched on again by somebody: followed again - the next band reaches it, the auto_off does not end it
    @Test
    void should_follow_a_held_light_switched_on_again() {
        final LightMemory memory = sent(known(11), 10, START).holding(CABIN);
        final Instant now = START.plusSeconds(120);

        final LightDecision decision = rules.pass(memory, open(now, Map.of(
            CABIN, new LightReading(true, "dashboard", START.plusSeconds(90)),
            VESTIBULE, new LightReading(true, "sauna", START))));

        assertThat(decision.next().held()).isEmpty();
        assertThat(decision.commands())
            .extracting(LightCommand::light, LightCommand::band, LightCommand::reason)
            .containsExactly(tuple(CABIN, 11, Reason.BAND), tuple(VESTIBULE, 11, Reason.BAND));
    }

    //its own off of the last end, before the colour of this episode, holds nothing
    @Test
    void should_not_hold_a_light_off_before_its_last_colour() {
        final LightMemory memory = sent(known(10), 10, START);

        final LightDecision decision = rules.pass(memory, open(START.plusSeconds(60), Map.of(
            CABIN, new LightReading(false, "dashboard", START.minusSeconds(600)))));

        assertThat(decision.next().held()).isEmpty();
    }

    @Test
    void should_switch_both_off_at_the_end_of_the_session() {
        final LightMemory memory = sent(known(10), 10, START).holding(CABIN);

        final LightDecision decision = rules.pass(memory, idle(START.plusSeconds(60)));

        assertThat(decision.commands()).containsExactly(LightCommand.off(CABIN), LightCommand.off(VESTIBULE));
        assertThat(decision.next().episode()).isNull();
        assertThat(decision.next().held()).isEmpty();
        assertThat(rules.pass(decision.next(), idle(START.plusSeconds(90))).commands()).isEmpty();
    }

    //the door rule cannot tell an empty sauna from people sitting quietly: nothing is switched off, the auto_off of the
    //controllers ends the lights (owner, 2026-12-14)
    @Test
    void should_switch_nothing_off_at_an_end_by_the_door() {
        final LightMemory memory = sent(known(30), 30, START);
        final SaunaSession ended = endedBy(EndedBy.DOOR);

        final LightDecision decision = rules.pass(memory,
            new LightSituation(true, null, ended, Map.of(), START.plus(Duration.ofHours(2))));

        assertThat(decision.commands()).isEmpty();
        assertThat(decision.next().episode()).isNull();
    }

    @Test
    void should_switch_both_off_at_an_end_by_hand() {
        final LightMemory memory = sent(known(30), 30, START);

        final LightDecision decision = rules.pass(memory,
            new LightSituation(true, null, endedBy(EndedBy.DASHBOARD), Map.of(), START.plus(Duration.ofHours(2))));

        assertThat(decision.commands()).containsExactly(LightCommand.off(CABIN), LightCommand.off(VESTIBULE));
    }

    //the session ended by the door reopened by a rise: the same start, followed and lit again
    @Test
    void should_light_a_session_reopened_after_an_end_by_the_door() {
        LightMemory memory = rules.pass(sent(known(30), 30, START),
            new LightSituation(true, null, endedBy(EndedBy.DOOR), Map.of(), START.plus(Duration.ofHours(2)))).next();

        final LightDecision decision = rules.pass(memory, open(START.plus(Duration.ofMinutes(130))));

        assertThat(decision.commands()).extracting(LightCommand::reason).containsExactly(Reason.SESSION, Reason.SESSION);
    }

    private static SaunaSession endedBy(final EndedBy endedBy) {
        final Instant end = START.plus(Duration.ofHours(2));
        return new SaunaSession(1L, START, new BigDecimal("4.0"), START.plusSeconds(1800), new BigDecimal("95.0"),
            START.plusSeconds(3600), end, endedBy);
    }

    //a new session after an end starts with nothing sent and nothing held
    @Test
    void should_light_a_new_session_anew() {
        final LightMemory memory = sent(known(10), 10, START).holding(CABIN);
        final Instant later = START.plus(Duration.ofHours(3));
        final SaunaSession next = new SaunaSession(2L, later, new BigDecimal("50.0"), null, new BigDecimal("50.0"),
            later, null, null);

        final LightDecision decision = rules.pass(memory, new LightSituation(true, next, Map.of(), later));

        assertThat(decision.commands()).extracting(LightCommand::reason).containsExactly(Reason.SESSION, Reason.SESSION);
        assertThat(decision.next().held()).isEmpty();
    }

    @Test
    void should_light_the_lights_not_on_when_the_door_opens() {
        final LightDecision decision = rules.door(known(LightRules.WHITE), new LightSituation(true, null, Map.of(
            CABIN, new LightReading(false, "dashboard", START), VESTIBULE, new LightReading(true, "sauna", START)),
            START));

        assertThat(decision.commands()).containsExactly(
            new LightCommand(CABIN, rules.colorOf(CABIN, LightRules.WHITE), LightRules.WHITE, Reason.DOOR));
    }

    //a light that could not be read is lit too: an on of a light already on is harmless
    @Test
    void should_light_a_light_not_known_when_the_door_opens() {
        assertThat(rules.door(known(12), idle(START)).commands())
            .containsExactly(
                new LightCommand(CABIN, rules.colorOf(CABIN, 12), 12, Reason.DOOR),
                new LightCommand(VESTIBULE, rules.colorOf(VESTIBULE, 12), 12, Reason.DOOR));
    }

    @Test
    void should_light_white_for_the_door_before_the_first_reading() {
        assertThat(rules.door(LightMemory.initial(), idle(START)).commands())
            .extracting(LightCommand::band)
            .containsExactly(LightRules.WHITE, LightRules.WHITE);
    }

    @Test
    void should_release_a_light_held_off_when_the_door_opens() {
        final LightMemory memory = sent(known(10), 10, START).holding(CABIN);

        final LightDecision decision = rules.door(memory, open(START.plusSeconds(600), Map.of(
            CABIN, new LightReading(false, "dashboard", START.plusSeconds(60)),
            VESTIBULE, new LightReading(true, "sauna", START))));

        assertThat(decision.commands()).extracting(LightCommand::light).containsExactly(CABIN);
        assertThat(decision.next().held()).isEmpty();
    }

    private LightMemory known(final int band) {
        return new LightMemory(band, START, null, Map.of(), Set.of());
    }

    //both lights took the colour of the band at that time, in the session of START
    private static LightMemory sent(final LightMemory memory, final int band, final Instant at) {
        return memory.following(START)
            .sentTo(CABIN, new Sent(at, band))
            .sentTo(VESTIBULE, new Sent(at, band));
    }

    private static LightSituation open(final Instant at) {
        return open(at, Map.of());
    }

    private static LightSituation open(final Instant at, final Map<Long, LightReading> lights) {
        return new LightSituation(true, SESSION, lights, at);
    }

    private static LightSituation idle(final Instant at) {
        return new LightSituation(true, null, Map.of(), at);
    }

    private static CabinReading reading(final String celsius, final int secondsAfterStart) {
        return new CabinReading(new BigDecimal(celsius), START.plusSeconds(secondsAfterStart));
    }
}
