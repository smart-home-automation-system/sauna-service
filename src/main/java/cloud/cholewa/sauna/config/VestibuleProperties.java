package cloud.cholewa.sauna.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The thermometer of the vestibule (HAS-603): the BLU H&T SAUNA VESTIBULE THERMOMETER (registry 165), heard by a BTHome
 * gateway, which is what the service reads.
 *
 * @param gateway the host of the gateway that holds the sensor locally, or {@code host:port} - SANCTUM BOOK, a 1PM
 *                Gen3 - from the manifest ({@code sauna-vestibule-gateway-address}). No default:
 *                {@code cholewa.required-properties} refuses the start without the variable
 * @param sensor  the Bluetooth address of the sensor as the gateway gives it, six pairs of hex digits joined by colons,
 *                from the manifest ({@code sauna-vestibule-sensor}); compared without regard to case. No default either
 */
@Validated
@ConfigurationProperties(prefix = "sauna.vestibule")
public record VestibuleProperties(
    @NotBlank String gateway,
    @NotBlank @Pattern(regexp = "\\p{XDigit}{2}(:\\p{XDigit}{2}){5}") String sensor
) {
}
