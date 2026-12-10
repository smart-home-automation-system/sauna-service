package cloud.cholewa.sauna.api.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.util.List;

/**
 * {@code GET /home/sauna/statistics} (HAS-593): the figures of every stored session, per month of its start (the oldest
 * first) and in total - computed by the database. The statistics start with the first session this service saw; the
 * history kept by heating-service before it is not counted (owner, 2026-12-08).
 */
public record StatisticsReply(List<Figures> months, Figures total) {

    /**
     * {@code month} - {@code yyyy-MM} of the house; left out in the total.<br>
     * {@code sessions} - how many sessions started, the open one included.<br>
     * {@code averageSecondsToReady} - the average time from the start to ready, over the sessions that got ready.<br>
     * {@code averageSeconds} - the average length, over the sessions that ended.<br>
     * {@code averagePeak}, {@code highestPeak} - over the peaks of the sessions, in C, the average to two decimals.<br>
     * A figure with nothing to count (no session got ready, none ended, none at all) is left out.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Figures(
        String month,
        long sessions,
        Long averageSecondsToReady,
        Long averageSeconds,
        BigDecimal averagePeak,
        BigDecimal highestPeak
    ) {
    }
}
