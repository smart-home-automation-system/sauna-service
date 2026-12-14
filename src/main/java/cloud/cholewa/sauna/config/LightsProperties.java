package cloud.cholewa.sauna.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.temporal.ChronoUnit;

/**
 * The two lights of the sauna following the cabin (HAS-606, the look agreed with the owner on 2026-12-14): white below
 * {@code whiteBelow}, from it the hues of the "aurora" every {@code step} from blue to red at {@code redFrom}. A bare
 * number of a duration is minutes.
 *
 * @param cabin               the light of the cabin in the registry (SAUNA MAIN, 127) - switched through light-service
 * @param vestibule           the light of the vestibule (SAUNA COOLING, 128)
 * @param cabinBrightness     the brightness of a hue in the cabin (1 - a glow to find the way, nearly unnoticed)
 * @param vestibuleBrightness the brightness of a hue in the vestibule (100 - its dark mahogany swallows the light)
 * @param whiteBelow          below this (C) both lights are white at 100 - the technical light of lighting the fire and
 *                            cleaning; from it the hues
 * @param redFrom             from this (C) the hue is red, the end of the scale
 * @param step                a new hue every this many C from {@code whiteBelow}
 * @param hysteresis          a new band is taken once a reading is this many C past the edge of the band shown, so a
 *                            cabin standing at an edge does not flicker between two hues
 * @param resendEvery         while a session lasts the command of each light is sent again this often - shorter than the
 *                            auto_off of 30 min the two controllers keep as the safety
 * @param automatic           whether the commands leave the service; while false it decides and logs, and sends nothing.
 *                            From the manifest ({@code sauna-lights-automatic}), false without it
 */
@Validated
@ConfigurationProperties(prefix = "sauna.lights")
public record LightsProperties(
    @Positive long cabin,
    @Positive long vestibule,
    @Min(1) @Max(100) int cabinBrightness,
    @Min(1) @Max(100) int vestibuleBrightness,
    @NotNull @DecimalMin("20") @DecimalMax("80") BigDecimal whiteBelow,
    @NotNull @DecimalMin("30") @DecimalMax("125") BigDecimal redFrom,
    @NotNull @DecimalMin("0.5") @DecimalMax("10") BigDecimal step,
    @NotNull @DecimalMin("0") @DecimalMax("5") BigDecimal hysteresis,
    @NotNull @DurationMin(minutes = 5) @DurationMax(minutes = 25) @DurationUnit(ChronoUnit.MINUTES) Duration resendEvery,
    boolean automatic
) {

    //one light commanded as two would never tell the cabin from the vestibule
    @AssertTrue(message = "cabin and vestibule must be two lights")
    boolean isTwoLights() {
        return cabin != vestibule;
    }

    //a scale with no hue between white and red would be no scale
    @AssertTrue(message = "red-from must be at least one step above white-below")
    boolean isScale() {
        return whiteBelow == null || redFrom == null || step == null
            || redFrom.subtract(whiteBelow).compareTo(step) >= 0;
    }
}
