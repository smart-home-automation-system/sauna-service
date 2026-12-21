package cloud.cholewa.sauna.api.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * {@code GET /home/sauna} (HAS-592, HAS-593): what the service knows of the cabin now.<br>
 * {@code temperature} - the last reading of the cabin probe, in C, however old; left out while the service has not read
 * the probe since its start - never a default.<br>
 * {@code measuredAt} - when that reading was taken, wall-clock time of the house; left out with it.<br>
 * {@code stale} - no reading for 3 min (six polls) or none at all: the temperature is not the cabin of now.<br>
 * {@code session} - the open session (HAS-593); left out while the sauna is idle, and before the service read its
 * sessions back after a start.<br>
 * {@code preheat} - the preheat plug of the vestibule (HAS-595) and its automation (HAS-596); always there.<br>
 * {@code door} - the entrance door of the sauna building as its sensor last reported it (HAS-605); left out until the
 * first report - never a default.<br>
 * {@code vestibule} - the thermometer of the vestibule of the sauna building (HAS-603); left out while the service has
 * not read it since its start - never a default.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SaunaReply(BigDecimal temperature, LocalDateTime measuredAt, boolean stale, Session session,
                         Preheat preheat, Door door, Vestibule vestibule) {

    /**
     * {@code temperature} - the last reading of the thermometer of the vestibule, in C, however old.<br>
     * {@code measuredAt} - when its gateway heard the sensor send it, wall-clock time of the house, to the second.<br>
     * {@code stale} - nothing heard for 5 min (the sensor sends about once a minute): the temperature is not the
     * vestibule of now.
     */
    public record Vestibule(BigDecimal temperature, LocalDateTime measuredAt, boolean stale) {
    }

    /**
     * {@code state} - {@code open} or {@code closed}, as the sensor reported it last.<br>
     * {@code changedAt} - when that report arrived, wall-clock time of the house, to the second. The sensor reports only
     * on a move: an old time is a door not moved since, never a sensor known to be silent.
     */
    public record Door(String state, LocalDateTime changedAt) {
    }

    /**
     * {@code reachable} - the plug answered its last read, within the last 2 min; false before the first read too.<br>
     * {@code on}, {@code power} (W) - the output and the draw of that read; left out while the plug is not reachable -
     * never read as off.<br>
     * {@code safetyOffAt} - when the running timer of the plug switches it over (the safety timer of an on); left out
     * while none runs or the plug is not reachable.<br>
     * {@code since}, {@code reason} ({@code manual} / {@code session}) - the open preheat of the service; left out while
     * none is open. A preheat stays open while the plug is off - the load shedding of energy-service may have cut it.<br>
     * {@code endsAt} - when an open preheat by hand ends by itself (no session open); left out otherwise.<br>
     * {@code automation} - the automation of the preheat (HAS-596); always there.<br>
     * The times are wall-clock time of the house, to the second.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Preheat(boolean reachable, Boolean on, BigDecimal power, LocalDateTime safetyOffAt,
                          LocalDateTime since, String reason, LocalDateTime endsAt, Automation automation) {
    }

    /**
     * The automation of the preheat (HAS-596) - also the answer of {@code PUT /home/sauna/preheat/automation}.<br>
     * {@code enabled} - the switch: a session switches the heater on at its start, renews its timer and switches it off
     * at its end; left out while the service has not read it yet - never a default.<br>
     * {@code automatic} - {@code sauna.preheat.automatic} of the manifest: false while the automation only decides and
     * logs, and sends nothing, whatever the switch (true in the manifest since HAS-613).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Automation(Boolean enabled, boolean automatic) {
    }

    /**
     * {@code state} - {@code heating} until the cabin first went above the ready threshold, then {@code ready}.<br>
     * {@code startedAt}, {@code readyAt} - wall-clock time of the house, to the second; {@code readyAt} left out while
     * heating.<br>
     * {@code peak} - the highest reading of the session so far, in C.<br>
     * {@code readyForecastAt} - when the session is expected to be ready (HAS-602), wall-clock time of the house, to the
     * second: the rise of the last 5 min carried on to the ready threshold. Only while heating, the cabin at 20 C or more
     * and rising steadily by 1 C a minute or more, and not stale; left out otherwise - never a guess.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Session(String state, LocalDateTime startedAt, LocalDateTime readyAt, BigDecimal peak,
                          LocalDateTime readyForecastAt) {
    }
}
