package cloud.cholewa.sauna.preheat;

import java.time.Instant;

/**
 * The open preheat (HAS-595): a row of sauna_preheat not ended yet.
 *
 * @param id        the row; {@code null} until it is stored
 * @param startedAt when the service switched the plug on for it
 * @param reason    by hand or with a session (HAS-596)
 * @param startedBy the member who pressed the button; {@code null} for a preheat of a session
 */
public record Preheat(Long id, Instant startedAt, PreheatReason reason, String startedBy) {

    Preheat withId(final Long stored) {
        return new Preheat(stored, startedAt, reason, startedBy);
    }
}
