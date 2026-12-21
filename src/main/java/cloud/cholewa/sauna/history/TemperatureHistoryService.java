package cloud.cholewa.sauna.history;

import cloud.cholewa.sauna.api.model.TemperatureHistoryReply;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;

//The history of a temperature - the cabin (HAS-592) and, since HAS-603, the vestibule - for the charts of the dashboard
//(HAS-599): one range a request, read in one statement - a request holds one connection of the pool of 2, the other
//stays free for the stores of the readings
@Service
@RequiredArgsConstructor
public class TemperatureHistoryService {

    private final TemperatureRepository repository;

    public Mono<TemperatureHistoryReply> history(
        final TemperatureSeries series,
        final LocalDateTime from,
        final LocalDateTime to
    ) {
        return Mono.fromCallable(() -> new HistoryRange(from, to))
            .flatMap(range -> historyOf(series, range));
    }

    private Mono<TemperatureHistoryReply> historyOf(final TemperatureSeries series, final HistoryRange range) {
        final long bucketSeconds = range.bucket().toSeconds();
        return repository.history(series, range.from(), range.to(), bucketSeconds)
            .collectList()
            .map(points -> new TemperatureHistoryReply(range.from(), range.to(), bucketSeconds, points));
    }
}
