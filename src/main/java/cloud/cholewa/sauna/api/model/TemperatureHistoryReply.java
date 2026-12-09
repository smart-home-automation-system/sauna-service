package cloud.cholewa.sauna.api.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * {@code GET /home/sauna/temperature/history} (HAS-592): the temperature of the cabin over a range, in buckets of one
 * width - the shape of the histories of weather-service and water-service.<br>
 * {@code from}, {@code to} - the range as it was asked for; it includes its start and not its end.<br>
 * {@code bucketSeconds} - the width of a bucket, chosen by the service from the length of the range: 60 up to 12 h,
 * 300 up to 2 days, 1800 up to 8 days, 7200 up to 31 days.<br>
 * {@code points} - one per bucket that holds a stored reading, oldest first. A reading is stored on a change of 0.2 C or
 * every 10 min, so in buckets of a minute a steady cabin leaves buckets without a point; two points further apart than
 * 10 min (or than {@code bucketSeconds}, when wider) are a gap - the probe was silent or the service did not run.<br>
 * Every date-time is wall-clock time of the house, as the readings are stored.
 */
public record TemperatureHistoryReply(
    LocalDateTime from,
    LocalDateTime to,
    long bucketSeconds,
    List<Point> points
) {

    /**
     * {@code at} - the start of the bucket, aligned to the clock of the house, not to the range.<br>
     * {@code avg}, {@code min}, {@code max} - over the stored readings of the bucket within the range, in C; the average
     * rounded to 2 decimals.
     */
    public record Point(LocalDateTime at, BigDecimal avg, BigDecimal min, BigDecimal max) {
    }
}
