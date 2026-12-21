package cloud.cholewa.sauna.api;

import cloud.cholewa.sauna.api.model.SaunaReply;
import cloud.cholewa.sauna.api.model.TemperatureHistoryReply;
import cloud.cholewa.sauna.history.TemperatureHistoryService;
import cloud.cholewa.sauna.history.TemperatureSeries;
import cloud.cholewa.sauna.service.SaunaService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;

//The reads of the sauna (HAS-592) under the base path /home/sauna - routed by the gateway from HAS-597, read by the
//dashboard from HAS-599. The date-times of the history are wall-clock time of the house, as the histories of
//weather-service and water-service take them; since HAS-603 the history of the vestibule beside the one of the cabin
@RestController
@RequiredArgsConstructor
public class SaunaController {

    static final String LOCAL_DATE_TIME = "yyyy-MM-dd'T'HH:mm:ss";

    private final SaunaService saunaService;
    private final TemperatureHistoryService historyService;

    @GetMapping
    public Mono<SaunaReply> state() {
        return saunaService.state();
    }

    //at most 31 days; 400 INVALID_RANGE otherwise
    @GetMapping("/temperature/history")
    public Mono<TemperatureHistoryReply> history(
        @RequestParam @DateTimeFormat(pattern = LOCAL_DATE_TIME) final LocalDateTime from,
        @RequestParam @DateTimeFormat(pattern = LOCAL_DATE_TIME) final LocalDateTime to
    ) {
        return historyService.history(TemperatureSeries.CABIN, from, to);
    }

    //the history of the vestibule (HAS-603), by the rules of the cabin: at most 31 days; 400 INVALID_RANGE otherwise
    @GetMapping("/vestibule/temperature/history")
    public Mono<TemperatureHistoryReply> vestibuleHistory(
        @RequestParam @DateTimeFormat(pattern = LOCAL_DATE_TIME) final LocalDateTime from,
        @RequestParam @DateTimeFormat(pattern = LOCAL_DATE_TIME) final LocalDateTime to
    ) {
        return historyService.history(TemperatureSeries.VESTIBULE, from, to);
    }
}
