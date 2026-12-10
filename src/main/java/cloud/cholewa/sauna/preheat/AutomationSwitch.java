package cloud.cholewa.sauna.preheat;

import cloud.cholewa.sauna.config.PreheatProperties;
import cloud.cholewa.sauna.error.InvalidAutomationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The switch of the automation of the preheat (HAS-596): {@code PUT /home/sauna/preheat/automation}, kept in
 * sauna_preheat_automation and in memory once read. Switched off, a session no longer switches the heater on nor renews
 * its timer; a preheat a session opened still ends with it. Beside it the property {@code sauna.preheat.automatic} of the
 * manifest: while false nothing of the automation leaves the service, whatever the switch.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AutomationSwitch {

    private final AutomationRepository repository;
    private final PreheatProperties properties;

    //null until read from the database, and after a write that failed or was cut off
    private final AtomicReference<Boolean> known = new AtomicReference<>();

    //the switch as last read or written - empty while not known
    public Optional<Boolean> known() {
        return Optional.ofNullable(known.get());
    }

    //sauna.preheat.automatic: whether the automation sends its commands, or decides and logs only
    public boolean automatic() {
        return properties.automatic();
    }

    //read from the database while not known
    Mono<Boolean> enabled() {
        return Mono.fromSupplier(known::get)
            .switchIfEmpty(Mono.defer(this::read));
    }

    //400 INVALID_AUTOMATION without the value; memory changes only after the store
    public Mono<Boolean> set(final Boolean enabled) {
        return Mono.justOrEmpty(enabled)
            .switchIfEmpty(Mono.error(InvalidAutomationException::new))
            .flatMap(this::stored);
    }

    private Mono<Boolean> stored(final boolean enabled) {
        return repository.set(enabled)
            .then(Mono.fromSupplier(() -> keep(enabled)))
            .doOnError(failure -> known.set(null))
            .doOnCancel(() -> known.set(null));
    }

    private boolean keep(final boolean enabled) {
        known.set(enabled);
        log.info("The automation of the preheat of the sauna switched {}", enabled ? "on" : "off");
        return enabled;
    }

    private Mono<Boolean> read() {
        return repository.enabled()
            .doOnNext(known::set);
    }
}
