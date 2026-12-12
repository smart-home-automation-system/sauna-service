package cloud.cholewa.sauna.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;

import java.math.BigDecimal;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

//The rules of the sessions (HAS-593) and of the stall told (HAS-594), application.yaml as the pod reads it
class SessionPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withInitializer(context -> context.getEnvironment().getPropertySources()
            .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Properties.class);

    //the values the three recorded sessions were read with
    @Test
    void should_read_the_first_values() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home")
            .run(context -> assertThat(context.getBean(SessionProperties.class)).isEqualTo(new SessionProperties(
                new BigDecimal("3"), Duration.ofMinutes(10), new BigDecimal("65"), new BigDecimal("62"),
                Duration.ofMinutes(10), Duration.ofMinutes(90), Duration.ofMinutes(20), new BigDecimal("50"),
                Duration.ofMinutes(45))));
    }

    //without the unit a bare number would bind as milliseconds: every reading below 62 C would end a session at once
    @Test
    void should_read_a_bare_number_as_minutes() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna.session.end-after=15")
            .run(context -> assertThat(context.getBean(SessionProperties.class).endAfter())
                .isEqualTo(Duration.ofMinutes(15)));
    }

    @Test
    void should_read_the_stall_as_minutes() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna.session.stalled-after=25")
            .run(context -> assertThat(context.getBean(SessionProperties.class).stalledAfter())
                .isEqualTo(Duration.ofMinutes(25)));
    }

    //the silence of the door that ends a session (HAS-605): a bare number is minutes
    @Test
    void should_read_the_door_silence_as_minutes() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna.session.door-silent=50")
            .run(context -> assertThat(context.getBean(SessionProperties.class).doorSilent())
                .isEqualTo(Duration.ofMinutes(50)));
    }

    //a stall told after the abandoned rule would never be told: stalled-after=90 equals abandoned-after
    @ParameterizedTest
    @ValueSource(strings = {"sauna.session.start-rise=0.5", "sauna.session.start-within=PT30S",
        "sauna.session.end-after=61", "sauna.session.abandoned-after=5", "sauna.session.ready-above=121",
        "sauna.session.end-below=70", "sauna.session.rearm-below=62", "sauna.session.stalled-after=4",
        "sauna.session.stalled-after=90", "sauna.session.door-silent=9", "sauna.session.door-silent=181"})
    void should_not_start_with_a_rule_out_of_bounds(final String rule) {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", rule)
            .run(context -> assertThat(context).hasFailed());
    }

    @Configuration
    @EnableConfigurationProperties(SessionProperties.class)
    static class Properties {
    }
}
