package cloud.cholewa.sauna.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;

import java.math.BigDecimal;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

//The lights of the sauna (HAS-606): the look agreed with the owner on 2026-12-14 as application.yaml gives it (red from
//80 C, a hue every 1 C, the hysteresis of 0.5 C), the commands sent only when the manifest says so, the re-send before
//the auto_off of 30 min of the controllers
class LightsPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withInitializer(context -> context.getEnvironment().getPropertySources()
            .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Properties.class);

    @Test
    void should_take_the_look_of_application_yaml() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home")
            .run(context -> assertThat(context.getBean(LightsProperties.class))
                .isEqualTo(new LightsProperties(127, 128, 1, 100, new BigDecimal("40"), new BigDecimal("80"),
                    new BigDecimal("1"), new BigDecimal("0.5"), Duration.ofMinutes(20), false)));
    }

    @Test
    void should_take_the_automatic_switch_from_the_manifest() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna-lights-automatic=true")
            .run(context -> assertThat(context.getBean(LightsProperties.class).automatic()).isTrue());
    }

    @Test
    void should_read_a_bare_number_as_minutes() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna.lights.resend-every=15")
            .run(context -> assertThat(context.getBean(LightsProperties.class).resendEvery())
                .isEqualTo(Duration.ofMinutes(15)));
    }

    //a re-send after the auto_off of 30 min would let the lights go dark in a session
    @Test
    void should_not_start_with_a_resend_near_the_auto_off() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna.lights.resend-every=30m")
            .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void should_not_start_with_a_scale_of_no_hue() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna.lights.red-from=40.5")
            .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void should_not_start_with_a_hysteresis_outside_its_bounds() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna.lights.hysteresis=-0.1")
            .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void should_not_start_with_one_light_for_both() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna.lights.vestibule=127")
            .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void should_not_start_with_a_brightness_outside_its_bounds() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna.lights.cabin-brightness=0")
            .run(context -> assertThat(context).hasFailed());
    }

    @Configuration
    @EnableConfigurationProperties(LightsProperties.class)
    static class Properties {
    }
}
