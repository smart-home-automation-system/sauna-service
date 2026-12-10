package cloud.cholewa.sauna.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The probe of the cabin (HAS-592): the Shelly 1 with the temperature add-on and its DS18B20 (registry 138, Gen1 - it
 * can only be polled).
 *
 * @param address the host of the device, or {@code host:port}, from the manifest ({@code sauna-probe-address}). No
 *                default: {@code cholewa.required-properties} refuses the start without the variable, before the binder
 *                would take the placeholder for an address
 */
@Validated
@ConfigurationProperties(prefix = "sauna.probe")
public record ProbeProperties(@NotBlank String address) {
}
