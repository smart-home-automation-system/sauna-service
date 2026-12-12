package cloud.cholewa.sauna.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.temporal.ChronoUnit;

/**
 * The rules that read a session of the sauna from the cabin temperature (HAS-593). The first values come from the three
 * sessions of 2026-11-28, 11-29 and 12-07 and every idle day since 2026-11-02 (an idle day never rose by more than
 * 1.5 C within 10 min). A bare number of a duration is minutes.
 *
 * @param startRise      a rise of this much (C) within {@code startWithin} starts a session
 * @param startWithin    the window of that rise
 * @param readyAbove     the first reading above this (C) makes the session ready
 * @param endBelow       after ready, the cabin below this (C) ...
 * @param endAfter       ... for this long without a break ends the session by cooling - the door dips seen on 29.11
 *                       (3 min below 62 C) must stay shorter
 * @param abandonedAfter a session never ready ends after this long without a new maximum
 * @param stalledAfter   a session heating and not ready that made no new maximum for this long is told as stalled
 *                       (HAS-594) - once a session; shorter than {@code abandonedAfter}
 * @param rearmBelow     after an end other than by cooling, a rise of the start rule reopens the same session while the
 *                       cabin has not fallen below this (C); below it a rise is a new session
 * @param doorSilent     after ready, a session whose entrance door was heard ends once the door stayed silent this long
 *                       and the cabin made no new maximum in that time (HAS-605) - 7.12: the last report 21:18, ended at
 *                       22:03
 */
@Validated
@ConfigurationProperties(prefix = "sauna.session")
public record SessionProperties(
    @NotNull @DecimalMin("1") @DecimalMax("20") BigDecimal startRise,
    @NotNull @DurationMin(minutes = 1) @DurationMax(minutes = 60) @DurationUnit(ChronoUnit.MINUTES) Duration startWithin,
    @NotNull @DecimalMin("30") @DecimalMax("120") BigDecimal readyAbove,
    @NotNull @DecimalMin("20") @DecimalMax("120") BigDecimal endBelow,
    @NotNull @DurationMin(minutes = 1) @DurationMax(minutes = 60) @DurationUnit(ChronoUnit.MINUTES) Duration endAfter,
    @NotNull @DurationMin(minutes = 10) @DurationMax(hours = 6) @DurationUnit(ChronoUnit.MINUTES) Duration abandonedAfter,
    @NotNull @DurationMin(minutes = 5) @DurationMax(hours = 3) @DurationUnit(ChronoUnit.MINUTES) Duration stalledAfter,
    @NotNull @DecimalMin("20") @DecimalMax("120") BigDecimal rearmBelow,
    @NotNull @DurationMin(minutes = 10) @DurationMax(hours = 3) @DurationUnit(ChronoUnit.MINUTES) Duration doorSilent
) {

    //a session could never end by cooling right after it got ready, or never be rearmed, with the bounds the other way
    @AssertTrue(message = "rearm-below must be below end-below, and end-below below ready-above")
    boolean isOrdered() {
        return rearmBelow == null || endBelow == null || readyAbove == null
            || (rearmBelow.compareTo(endBelow) < 0 && endBelow.compareTo(readyAbove) < 0);
    }

    //a stall told after the session was abandoned would never be told
    @AssertTrue(message = "stalled-after must be shorter than abandoned-after")
    boolean isStalledBeforeAbandoned() {
        return stalledAfter == null || abandonedAfter == null || stalledAfter.compareTo(abandonedAfter) < 0;
    }
}
