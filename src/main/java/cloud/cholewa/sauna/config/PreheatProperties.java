package cloud.cholewa.sauna.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.temporal.ChronoUnit;

/**
 * The preheat plug of the vestibule (HAS-595): the Plus Plug S SAUNA PREHEAT that feeds the fan heater. A bare number of
 * a duration is minutes.
 *
 * @param address        the host of the plug, or {@code host:port}, from the manifest ({@code sauna-preheat-address}).
 *                       No default: {@code cholewa.required-properties} refuses the start without the variable
 * @param withoutSession a preheat switched on by hand ends after this long while no session of the sauna is open (2 h)
 * @param safetyOff      every on of the service carries a timer of this length ({@code toggle_after} of
 *                       {@code Switch.Set}): the plug switches itself off after it even with the service gone (2 h 15
 *                       min, owner 2026-12-08) - longer than {@code withoutSession}, so the service ends a preheat
 *                       first
 * @param renewEvery     while a session lasts, the safety timer of the plug is renewed this often (HAS-596, 1 h) - an
 *                       on with a fresh timer, so a long evening is not cut; shorter than {@code safetyOff}
 * @param automatic      whether the automation of the preheat (HAS-596) sends its commands; while false it decides and
 *                       logs, and sends nothing - false until the camera is off the plug (the off at the end of a
 *                       session would cut it). From the manifest ({@code sauna-preheat-automatic}), false without it
 */
@Validated
@ConfigurationProperties(prefix = "sauna.preheat")
public record PreheatProperties(
    @NotBlank String address,
    @NotNull @DurationMin(minutes = 10) @DurationMax(hours = 6) @DurationUnit(ChronoUnit.MINUTES) Duration withoutSession,
    @NotNull @DurationMin(minutes = 15) @DurationMax(hours = 8) @DurationUnit(ChronoUnit.MINUTES) Duration safetyOff,
    @NotNull @DurationMin(minutes = 15) @DurationMax(hours = 4) @DurationUnit(ChronoUnit.MINUTES) Duration renewEvery,
    boolean automatic
) {

    //the timer of the plug would cut a preheat the service still holds open
    @AssertTrue(message = "safety-off must be longer than without-session")
    boolean isSafetyAfterTheEnd() {
        return withoutSession == null || safetyOff == null || safetyOff.compareTo(withoutSession) > 0;
    }

    //a renewal after the timer ran out would come too late
    @AssertTrue(message = "renew-every must be shorter than safety-off")
    boolean isRenewalBeforeTheSafety() {
        return renewEvery == null || safetyOff == null || renewEvery.compareTo(safetyOff) < 0;
    }
}
