package cloud.cholewa.sauna.api.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * {@code GET /home/sauna/sessions} (HAS-593): the sessions started within a range, the oldest first - the open one
 * included.<br>
 * {@code from}, {@code to} - the range as it was asked for; it includes its start and not its end.<br>
 * Every date-time is wall-clock time of the house, to the second.
 */
public record SessionsReply(LocalDateTime from, LocalDateTime to, List<Session> sessions) {

    /**
     * {@code startedAt}, {@code startTemperature} - when the start rule held and the cabin then (C).<br>
     * {@code readyAt} - the first reading above the ready threshold; left out for a session never ready.<br>
     * {@code peak}, {@code peakAt} - the highest reading of the session and when it was first read.<br>
     * {@code endedAt}, {@code endedBy} - when and by what the session ended ({@code dashboard}, {@code lights},
     * {@code door}, {@code cooled}, {@code abandoned}); both left out while it is open.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Session(
        LocalDateTime startedAt,
        BigDecimal startTemperature,
        LocalDateTime readyAt,
        BigDecimal peak,
        LocalDateTime peakAt,
        LocalDateTime endedAt,
        String endedBy
    ) {
    }
}
