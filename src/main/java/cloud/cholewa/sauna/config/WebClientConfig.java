package cloud.cholewa.sauna.config;

import io.netty.channel.ChannelOption;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

import java.time.Duration;

//The client of database-service (the household profiles, HAS-593), built from the injected builder so the calls are
//traced and logged by Logbook (cholewa-commons >= 1.10.0). A call now and then - a button of the dashboard - so a new
//connection each time: nothing idle in a pool to go stale after a restart of database-service (HAS-212)
@Configuration
public class WebClientConfig {

    static final Duration DATABASE_RESPONSE_TIMEOUT = Duration.ofSeconds(5);
    static final int DATABASE_CONNECT_TIMEOUT_MILLIS = 5000;

    //the builder is a prototype bean: every client gets its own copy
    @Bean
    WebClient databaseServiceWebClient(
        final WebClient.Builder webClientBuilder,
        final InternalServicesProperties services
    ) {
        final HttpClient httpClient = HttpClient.newConnection()
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, DATABASE_CONNECT_TIMEOUT_MILLIS)
            .responseTimeout(DATABASE_RESPONSE_TIMEOUT);
        return webClientBuilder.clone()
            .clientConnector(new ReactorClientHttpConnector(httpClient))
            .baseUrl(services.database().toString())
            .build();
    }
}
