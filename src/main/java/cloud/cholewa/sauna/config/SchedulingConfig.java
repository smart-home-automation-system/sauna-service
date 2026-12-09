package cloud.cholewa.sauna.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

//the poll of the cabin probe and the nightly retention of its history (HAS-592). Off under the test profile: a
//@SpringBootTest context would call the device and delete from the database
@Configuration
@EnableScheduling
@Profile("!test")
public class SchedulingConfig {
}
