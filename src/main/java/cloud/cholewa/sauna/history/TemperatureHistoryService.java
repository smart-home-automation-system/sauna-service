package cloud.cholewa.sauna.history;

import cloud.cholewa.sauna.api.model.TemperatureHistoryReply;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;

//The history of the cabin temperature (HAS-592) for the charts of the dashboard (HAS-599): one range a request, read in
//one statement - a request holds one connection of the pool of 2, the other stays free for the store of the probe
@Service
@RequiredArgsConstructor
public class TemperatureHistoryService {

    private final CabinTemperatureRepository repository;

    public Mono<TemperatureHistoryReply> history(final LocalDateTime from, final LocalDateTime to) {
        return Mono.fromCallable(() -> new HistoryRange(from, to))
            .flatMap(this::historyOf);
    }

    private Mono<TemperatureHistoryReply> historyOf(final HistoryRange range) {
        final long bucketSeconds = range.bucket().toSeconds();
        return repository.history(range.from(), range.to(), bucketSeconds)
            .collectList()
            .map(points -> new TemperatureHistoryReply(range.from(), range.to(), bucketSeconds, points));
    }
}
