package cloud.cholewa.sauna.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

//the time of the house: the image runs in Europe/Warsaw (TZ of the Dockerfile), so the zone of the clock is the zone the
//history is stored and answered in. A bean, so the tests move it
@Configuration
public class ClockConfig {

    @Bean
    Clock clock() {
        return Clock.systemDefaultZone();
    }
}
