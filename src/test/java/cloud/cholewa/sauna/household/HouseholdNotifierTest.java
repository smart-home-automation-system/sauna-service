package cloud.cholewa.sauna.household;

import cloud.cholewa.commons.notification.NotificationPublisher;
import cloud.cholewa.home.model.HouseholdEvent;
import cloud.cholewa.home.model.HouseholdNotification;
import cloud.cholewa.home.model.RoomName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

//HAS-594: the household category - the JSON of smart-home-sdk 1.31.0 notification-service 0.20.0 reads, true once the
//broker confirmed it, false (never an error) when it could not be told or the broker did not answer within 3 s
@ExtendWith(MockitoExtension.class)
class HouseholdNotifierTest {

    private static final HouseholdNotification READY = HouseholdNotification.builder()
        .event(HouseholdEvent.SAUNA_READY)
        .subject("Sauna")
        .deviceId(138L)
        .room(RoomName.SAUNA)
        .temperature(65.06)
        .reminder(0)
        .occurredAt(LocalDateTime.of(2026, 12, 7, 19, 44))
        .build();

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Mock(answer = Answers.RETURNS_SMART_NULLS)
    private NotificationPublisher notificationPublisher;

    private HouseholdNotifier notifier() {
        return new HouseholdNotifier(notificationPublisher, jsonMapper);
    }

    @Test
    void should_publish_the_payload_notification_service_reads() {
        final ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        when(notificationPublisher.publishHousehold(json.capture())).thenReturn(Mono.empty());

        notifier().tell(READY).as(StepVerifier::create).expectNext(true).verifyComplete();

        final JsonNode sent = jsonMapper.readTree(json.getValue());
        assertThat(sent.path("event").asString()).isEqualTo("sauna ready");
        assertThat(sent.path("subject").asString()).isEqualTo("Sauna");
        assertThat(sent.path("deviceId").asLong()).isEqualTo(138L);
        assertThat(sent.path("room").asString()).isEqualTo("sauna");
        assertThat(sent.path("temperature").asDouble()).isEqualTo(65.06);
        assertThat(sent.path("reminder").asInt()).isZero();
        assertThat(sent.path("occurredAt").asString()).isEqualTo("2026-12-07T19:44:00");
        verify(notificationPublisher).publishHousehold(json.getValue());
    }

    @Test
    void should_answer_false_when_the_broker_refuses() {
        when(notificationPublisher.publishHousehold(anyString()))
            .thenReturn(Mono.error(new IllegalStateException("nack")));

        notifier().tell(READY).as(StepVerifier::create).expectNext(false).verifyComplete();
    }

    @Test
    void should_cut_off_a_publish_after_three_seconds() {
        when(notificationPublisher.publishHousehold(anyString())).thenReturn(Mono.never());

        StepVerifier.withVirtualTime(() -> notifier().tell(READY))
            .thenAwait(Duration.ofSeconds(3))
            .expectNext(false)
            .verifyComplete();
    }
}
