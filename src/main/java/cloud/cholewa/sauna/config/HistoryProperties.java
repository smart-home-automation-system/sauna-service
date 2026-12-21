package cloud.cholewa.sauna.config;

import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.temporal.ChronoUnit;

/**
 * The history of the cabin temperature (HAS-592) and of the vestibule temperature (HAS-603).
 *
 * @param retention how long the rows of cabin_temperature and vestibule_temperature are kept (a year); older ones
 *                  are deleted every night ({@code TemperatureRetention}). A bare number is days: without the unit it
 *                  would bind as milliseconds and the first night would delete the whole history - hence the lower
 *                  bound of 31 days, the longest range the history answers. The upper bound of ten years keeps a value
 *                  meant in seconds from keeping everything forever
 */
@Validated
@ConfigurationProperties(prefix = "sauna.history")
public record HistoryProperties(
    @NotNull @DurationMin(days = 31) @DurationMax(days = 3650) @DurationUnit(ChronoUnit.DAYS) Duration retention
) {
}
