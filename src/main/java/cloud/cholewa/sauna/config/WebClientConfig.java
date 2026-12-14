package cloud.cholewa.sauna.config;

import io.netty.channel.ChannelOption;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

import java.net.URI;
import java.time.Duration;

//The clients of database-service (the household profiles, HAS-593), of energy-service (the load shedding, HAS-596) and
//of light-service (the lights of the sauna, HAS-606),
//built from the injected builder so the calls are traced and logged by Logbook (cholewa-commons >= 1.10.0). A call now
//and then - a button of the dashboard, an on of the automation of the preheat, two lights every 30 s while a session
//lasts - so a new connection each time: nothing
//idle in a pool to go stale after a restart of the service called (HAS-212)
@Configuration
public class WebClientConfig {

    static final Duration DATABASE_RESPONSE_TIMEOUT = Duration.ofSeconds(5);
    static final int DATABASE_CONNECT_TIMEOUT_MILLIS = 5000;
    //read inside the pass of the preheat plug (bounded at 25 s), beside a read and a command of the plug
    static final Duration ENERGY_RESPONSE_TIMEOUT = Duration.ofSeconds(3);
    static final int ENERGY_CONNECT_TIMEOUT_MILLIS = 3000;
    //read and commanded inside the pass of the lights (bounded at 29 s): two reads and two commands at most; a command
    //waits for light-service to send it to the RGBW2 (its Gen1 client, connect 3 s and answer 5 s)
    static final Duration LIGHT_RESPONSE_TIMEOUT = Duration.ofSeconds(10);
    static final int LIGHT_CONNECT_TIMEOUT_MILLIS = 3000;

    //the builder is a prototype bean: every client gets its own copy
    @Bean
    WebClient databaseServiceWebClient(
        final WebClient.Builder webClientBuilder,
        final InternalServicesProperties services
    ) {
        return client(webClientBuilder, services.database(), DATABASE_CONNECT_TIMEOUT_MILLIS, DATABASE_RESPONSE_TIMEOUT);
    }

    @Bean
    WebClient energyServiceWebClient(
        final WebClient.Builder webClientBuilder,
        final InternalServicesProperties services
    ) {
        return client(webClientBuilder, services.energy(), ENERGY_CONNECT_TIMEOUT_MILLIS, ENERGY_RESPONSE_TIMEOUT);
    }

    @Bean
    WebClient lightServiceWebClient(
        final WebClient.Builder webClientBuilder,
        final InternalServicesProperties services
    ) {
        return client(webClientBuilder, services.light(), LIGHT_CONNECT_TIMEOUT_MILLIS, LIGHT_RESPONSE_TIMEOUT);
    }

    private static WebClient client(
        final WebClient.Builder webClientBuilder,
        final URI service,
        final int connectTimeoutMillis,
        final Duration responseTimeout
    ) {
        final HttpClient httpClient = HttpClient.newConnection()
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, connectTimeoutMillis)
            .responseTimeout(responseTimeout);
        return webClientBuilder.clone()
            .clientConnector(new ReactorClientHttpConnector(httpClient))
            .baseUrl(service.toString())
            .build();
    }
}
