package cloud.cholewa.sauna;

import cloud.cholewa.commons.database.DatabaseProperties;
import cloud.cholewa.commons.notification.NotificationProperties;
import cloud.cholewa.commons.notification.NotificationPublisher;
import cloud.cholewa.sauna.config.ProbeProperties;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionNameStrategy;
import org.springframework.amqp.rabbit.core.RabbitOperations;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

//the profile is set here as well as in surefire: started from an IDE the class would otherwise come up with the home
//profile. HOSTNAME is set above the environment of the machine, to what Kubernetes puts there for a pod of this
//service, so the name of the connection reads the same on a workstation and in CI
@SpringBootTest(properties = "HOSTNAME=" + SaunaServiceApplicationTest.POD)
@ActiveProfiles("test")
class SaunaServiceApplicationTest {

    static final String POD = "sauna-service-7d9c5b8f6-x4k2p";

    @Autowired
    private ApplicationContext applicationContext;
    @Autowired
    private Environment environment;
    @Autowired
    private RabbitTemplate rabbitTemplate;
    @Autowired
    private CachingConnectionFactory connectionFactory;
    @Autowired
    private NotificationProperties notificationProperties;
    @Autowired
    private DatabaseProperties databaseProperties;
    @Autowired
    private ProbeProperties probeProperties;

    @Test
    void contextLoads() {
    }

    //the cluster ports of every service and the probe groups the manifest asks for - a 404 on the readiness path
    //crash-loops the pod
    @Test
    void should_listen_on_the_cluster_ports_with_the_probes() {
        assertThat(environment.getProperty("server.port")).isEqualTo("6200");
        assertThat(environment.getProperty("management.server.port")).isEqualTo("8200");
        assertThat(environment.getProperty("management.endpoint.health.probes.enabled", Boolean.class)).isTrue();
        assertThat(environment.getProperty("management.endpoints.web.exposure.include"))
            .isEqualTo("health,info,prometheus");
        assertThat(environment.getProperty("spring.webflux.base-path")).isEqualTo("/home/sauna");
    }

    //every trace is kept: the trace in the logs is the only record of a request
    @Test
    void should_sample_every_trace() {
        assertThat(environment.getProperty("management.tracing.sampling.probability", Double.class)).isEqualTo(1.0);
        assertThat(environment.getProperty("spring.reactor.context-propagation")).isEqualTo("auto");
    }

    //the pool is this service's share of the 47 connections of the managed database (HAS-591); a lost or mistyped key
    //falls back to the library default without a sound
    @Test
    void should_keep_the_connection_pool_at_its_share_of_the_database_budget() {
        assertThat(databaseProperties.pool().maxSize()).isEqualTo(2);
    }

    //neither password has a default: the start is refused without them, before the first bean
    @Test
    void should_require_the_passwords_of_the_broker_and_the_database() {
        assertThat(environment.getProperty("cholewa.required-properties[0].property"))
            .isEqualTo("spring.rabbitmq.password");
        assertThat(environment.getProperty("cholewa.required-properties[0].variable")).isEqualTo("rabbitmq-password");
        assertThat(environment.getProperty("cholewa.required-properties[1].property")).isEqualTo("database.password");
        assertThat(environment.getProperty("cholewa.required-properties[1].variable")).isEqualTo("database-password");
    }

    //the address of the cabin probe has no default either (HAS-592), and a context test points it at an address nothing
    //listens on
    @Test
    void should_require_the_address_of_the_cabin_probe() {
        assertThat(environment.getProperty("cholewa.required-properties[2].property")).isEqualTo("sauna.probe.address");
        assertThat(environment.getProperty("cholewa.required-properties[2].variable")).isEqualTo("sauna-probe-address");
        assertThat(probeProperties.address()).isEqualTo("localhost:1");
    }

    //the gateway and the address of the thermometer of the vestibule have no default either (HAS-603)
    @Test
    void should_require_the_gateway_and_the_sensor_of_the_vestibule() {
        assertThat(environment.getProperty("cholewa.required-properties[4].property"))
            .isEqualTo("sauna.vestibule.gateway");
        assertThat(environment.getProperty("cholewa.required-properties[4].variable"))
            .isEqualTo("sauna-vestibule-gateway-address");
        assertThat(environment.getProperty("cholewa.required-properties[5].property"))
            .isEqualTo("sauna.vestibule.sensor");
        assertThat(environment.getProperty("cholewa.required-properties[5].variable"))
            .isEqualTo("sauna-vestibule-sensor");
    }

    //the poll of the probe and the retention never run in a context test: neither the device nor the database is called
    @Test
    void should_schedule_nothing_in_tests() {
        assertThat(applicationContext.getBeansOfType(ScheduledAnnotationBeanPostProcessor.class)).isEmpty();
    }

    //Flyway is off in a context test, and the pool opens nothing eagerly: no test reaches a database
    @Test
    void should_leave_the_database_alone_in_tests() {
        assertThat(environment.getProperty("spring.flyway.enabled", Boolean.class)).isFalse();
    }

    //the passes to come run on the pool of the library: with one thread a hung pass stopped every task of
    //blinds-service on 2026-10-22
    @Test
    void should_give_the_scheduled_tasks_a_pool() {
        assertThat(environment.getProperty("spring.task.scheduling.pool.size", Integer.class)).isEqualTo(10);
    }

    //what the notification publisher relies on and only application.yaml provides: without confirms, returns and the
    //mandatory flag a message matching no queue counts as sent, and without the observation the trace ends at the
    //queue. No getter for the observation, hence the reflection
    @Test
    void should_publish_notifications_with_confirms_returns_and_tracing() {
        assertThat(connectionFactory.isPublisherConfirms()).isTrue();
        assertThat(connectionFactory.isPublisherReturns()).isTrue();
        assertThat(connectionFactory.getVirtualHost()).isEqualTo("/notification");
        assertThat(connectionFactory.getUsername()).isEqualTo("notification");
        assertThat(rabbitTemplate.isMandatoryFor(new Message(new byte[0]))).isTrue();
        assertThat(ReflectionTestUtils.getField(rabbitTemplate, "observationEnabled")).isEqualTo(true);
    }

    //the publisher is the one of cholewa-commons over the auto-configured template, the only RabbitOperations of the
    //context - no second connection and no copy of NotificationRabbitConfig
    @Test
    void should_publish_notifications_with_the_publisher_of_the_library() {
        final NotificationPublisher publisher =
            applicationContext.getBean("cholewaNotificationPublisher", NotificationPublisher.class);

        assertThat(applicationContext.getBeansOfType(NotificationPublisher.class))
            .containsOnlyKeys("cholewaNotificationPublisher");
        assertThat(applicationContext.getBeansOfType(RabbitOperations.class).values()).containsExactly(rabbitTemplate);
        assertThat(ReflectionTestUtils.getField(publisher, "rabbitOperations")).isSameAs(rabbitTemplate);
    }

    //"prod" is what the pod runs with: the home profile has no document of its own, and the manifest sets nothing.
    //The test document leaves it as it is - nothing in a test publishes - and the local document switches to "dev"
    @Test
    void should_publish_notifications_of_production_to_the_notification_exchange() {
        assertThat(notificationProperties.enabled()).isTrue();
        assertThat(notificationProperties.exchange()).isEqualTo("notification");
        assertThat(notificationProperties.env()).isEqualTo("prod");
        assertThat(notificationProperties.confirmTimeout()).isEqualTo(Duration.ofSeconds(10));
    }

    //the strategy of cholewa-commons: the broker shows the connection under the name of the pod
    @Test
    void should_name_the_connection_after_the_pod_with_the_strategy_of_the_library() {
        final ConnectionNameStrategy strategy =
            applicationContext.getBean("cholewaPodConnectionNameStrategy", ConnectionNameStrategy.class);

        assertThat(applicationContext.getBeansOfType(ConnectionNameStrategy.class))
            .containsOnlyKeys("cholewaPodConnectionNameStrategy");
        assertThat(ReflectionTestUtils.getField(connectionFactory, "connectionNameStrategy")).isSameAs(strategy);
        assertThat(strategy.obtainNewConnectionName(connectionFactory)).isEqualTo(POD);
    }
}
