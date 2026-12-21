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

//The address of the cabin probe (HAS-592) comes from the manifest alone, application.yaml as the pod reads it
class ProbePropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withInitializer(context -> context.getEnvironment().getPropertySources()
            .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Properties.class);

    @Test
    void should_take_the_address_from_the_variable_of_the_manifest() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna-probe-address=192.0.2.42")
            .run(context -> assertThat(context.getBean(ProbeProperties.class).address()).isEqualTo("192.0.2.42"));
    }

    //no default: without the variable the binder would take the placeholder for the address, so the list of
    //cholewa.required-properties refuses the start before the first bean
    @Test
    void should_not_start_without_the_variable() {
        new ApplicationContextRunner()
            .withInitializer(context -> context.getEnvironment().getPropertySources()
                .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(RequiredPropertiesAutoConfiguration.class))
            .withPropertyValues("spring.profiles.active=home", "rabbitmq-password=publisherSecret",
                "database-password=databaseSecret", "sauna-preheat-address=192.0.2.43",
                "sauna-vestibule-gateway-address=192.0.2.44", "sauna-vestibule-sensor=7c:c6:b6:80:0b:b4")
            .run(context -> assertThat(context.getStartupFailure())
                .hasMessage("A required property has no value: sauna.probe.address (set sauna-probe-address)"));
    }

    @Test
    void should_not_start_with_a_blank_address() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "sauna-probe-address= ")
            .run(context -> assertThat(context).hasFailed());
    }

    @Configuration
    @EnableConfigurationProperties(ProbeProperties.class)
    static class Properties {
    }
}
