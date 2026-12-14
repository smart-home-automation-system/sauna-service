package cloud.cholewa.sauna.config;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;

/**
 * The services this one calls inside the cluster, by k8s DNS. {@code database} - database-service: the household
 * profiles the member who presses a button of the Sauna view is checked against (HAS-593). {@code energy} - energy-service:
 * its load shedding, during which the automation of the preheat never switches the heater on (HAS-596). {@code light} -
 * light-service: the two lights of the sauna, read and commanded under the source {@code sauna} (HAS-606).
 */
@Validated
@ConfigurationProperties("internal.service")
public record InternalServicesProperties(@NotNull URI database, @NotNull URI energy, @NotNull URI light) {
}
