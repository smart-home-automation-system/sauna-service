package cloud.cholewa.sauna.config;

import cloud.cholewa.commons.startup.RequiredPropertiesAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

//The gateway and the Bluetooth address of the thermometer of the vestibule (HAS-603) come from the manifest alone,
//application.yaml as the pod reads it
class VestibulePropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withInitializer(context -> context.getEnvironment().getPropertySources()
            .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Properties.class);

    @Test
    void should_take_the_gateway_and_the_sensor_from_the_variables_of_the_manifest() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna-vestibule-gateway-address=192.0.2.44",
                "sauna-vestibule-sensor=7c:c6:b6:80:0b:b4")
            .run(context -> assertThat(context.getBean(VestibuleProperties.class))
                .isEqualTo(new VestibuleProperties("192.0.2.44", "7c:c6:b6:80:0b:b4")));
    }

    //no default: without the variables the binder would take the placeholders for the values, so the list of
    //cholewa.required-properties refuses the start before the first bean
    @Test
    void should_not_start_without_the_variables() {
        new ApplicationContextRunner()
            .withInitializer(context -> context.getEnvironment().getPropertySources()
                .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(RequiredPropertiesAutoConfiguration.class))
            .withPropertyValues("spring.profiles.active=home", "rabbitmq-password=publisherSecret",
                "database-password=databaseSecret", "sauna-probe-address=192.0.2.42",
                "sauna-preheat-address=192.0.2.43")
            .run(context -> assertThat(context.getStartupFailure()).hasMessage("A required property has no value: "
                + "sauna.vestibule.gateway (set sauna-vestibule-gateway-address), "
                + "sauna.vestibule.sensor (set sauna-vestibule-sensor)"));
    }

    //an address the gateway would never give is a typo of the manifest, refused at the start
    @Test
    void should_not_start_with_a_sensor_that_is_no_bluetooth_address() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna-vestibule-gateway-address=192.0.2.44",
                "sauna-vestibule-sensor=7c:c6:b6:80:0b")
            .run(context -> assertThat(context).hasFailed());
    }

    @Configuration
    @EnableConfigurationProperties(VestibuleProperties.class)
    static class Properties {
    }
}
