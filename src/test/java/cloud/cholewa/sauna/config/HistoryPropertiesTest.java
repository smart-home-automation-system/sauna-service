package cloud.cholewa.sauna.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

//The retention of the cabin temperature (HAS-592), application.yaml as the pod reads it
class HistoryPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withInitializer(context -> context.getEnvironment().getPropertySources()
            .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Properties.class);

    @Test
    void should_keep_the_readings_for_a_year() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home")
            .run(context -> assertThat(context.getBean(HistoryProperties.class).retention())
                .isEqualTo(Duration.ofDays(365)));
    }

    //without the unit a bare number would bind as milliseconds and the first night would delete everything
    @Test
    void should_read_a_bare_number_as_days() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna.history.retention=400")
            .run(context -> assertThat(context.getBean(HistoryProperties.class).retention())
                .isEqualTo(Duration.ofDays(400)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sauna.history.retention=30", "sauna.history.retention=PT12H",
        "sauna.history.retention=3651"})
    void should_not_start_with_a_retention_out_of_bounds(final String retention) {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", retention)
            .run(context -> assertThat(context).hasFailed());
    }

    @Configuration
    @EnableConfigurationProperties(HistoryProperties.class)
    static class Properties {
    }
}
