package cloud.cholewa.sauna.config;

import cloud.cholewa.commons.startup.RequiredPropertiesAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

//The preheat plug (HAS-595): its address from the manifest alone, the 2 h of a preheat by hand and the safety timer of
//2 h 15 min (owner, 2026-12-08), the renewal every hour and the automation off without the manifest (HAS-596),
//application.yaml as the pod reads it
class PreheatPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withInitializer(context -> context.getEnvironment().getPropertySources()
            .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Properties.class);

    @Test
    void should_take_the_address_and_the_times_of_application_yaml() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna-probe-address=192.0.2.42",
                "sauna-preheat-address=192.0.2.43")
            .run(context -> assertThat(context.getBean(PreheatProperties.class))
                .isEqualTo(new PreheatProperties("192.0.2.43", Duration.ofHours(2), Duration.ofMinutes(135),
                    Duration.ofHours(1), false)));
    }

    //HAS-596: the automation sends its commands only when the manifest says so
    @Test
    void should_take_the_automatic_switch_from_the_manifest() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna-preheat-address=192.0.2.43",
                "sauna-preheat-automatic=true")
            .run(context -> assertThat(context.getBean(PreheatProperties.class).automatic()).isTrue());
    }

    //a renewal after the timer ran out would come too late
    @Test
    void should_not_start_with_a_renewal_not_shorter_than_the_safety_timer() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna-preheat-address=192.0.2.43",
                "sauna.preheat.renew-every=135m")
            .run(context -> assertThat(context).hasFailed());
    }

    //a bare number is minutes
    @Test
    void should_read_a_bare_number_as_minutes() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna-preheat-address=192.0.2.43",
                "sauna.preheat.without-session=90", "sauna.preheat.safety-off=100")
            .run(context -> {
                final PreheatProperties properties = context.getBean(PreheatProperties.class);
                assertThat(properties.withoutSession()).isEqualTo(Duration.ofMinutes(90));
                assertThat(properties.safetyOff()).isEqualTo(Duration.ofMinutes(100));
            });
    }

    @Test
    void should_not_start_without_the_variable() {
        new ApplicationContextRunner()
            .withInitializer(context -> context.getEnvironment().getPropertySources()
                .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(RequiredPropertiesAutoConfiguration.class))
            .withPropertyValues("spring.profiles.active=home", "rabbitmq-password=publisherSecret",
                "database-password=databaseSecret", "sauna-probe-address=192.0.2.42",
                "sauna-vestibule-gateway-address=192.0.2.44", "sauna-vestibule-sensor=7c:c6:b6:80:0b:b4")
            .run(context -> assertThat(context.getStartupFailure())
                .hasMessage("A required property has no value: sauna.preheat.address (set sauna-preheat-address)"));
    }

    //the timer of the plug would cut a preheat the service still holds open
    @Test
    void should_not_start_with_a_safety_timer_not_longer_than_a_preheat() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna-preheat-address=192.0.2.43",
                "sauna.preheat.without-session=120m", "sauna.preheat.safety-off=120m")
            .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void should_not_start_with_times_outside_their_bounds() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna-preheat-address=192.0.2.43",
                "sauna.preheat.without-session=5m")
            .run(context -> assertThat(context).hasFailed());
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna-preheat-address=192.0.2.43",
                "sauna.preheat.safety-off=9h")
            .run(context -> assertThat(context).hasFailed());
    }

    @Configuration
    @EnableConfigurationProperties(PreheatProperties.class)
    static class Properties {
    }
}
