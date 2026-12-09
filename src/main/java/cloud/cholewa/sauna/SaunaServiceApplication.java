package cloud.cholewa.sauna;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class SaunaServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(SaunaServiceApplication.class, args);
    }

}
