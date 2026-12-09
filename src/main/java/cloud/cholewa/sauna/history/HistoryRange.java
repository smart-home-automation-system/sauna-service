package cloud.cholewa.sauna.history;

import cloud.cholewa.sauna.error.InvalidRangeException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * The range a history of the cabin is asked for and the width of the buckets it is answered in (HAS-592) - the rules of
 * the history of weather-service and water-service, so the charts of the dashboard need no new client logic, with a
 * bucket of a minute for a range up to {@link #EVENING} (one evening of the sauna, 720 points at most). Outside the
 * rules 400 {@code INVALID_RANGE}.
 */
record HistoryRange(LocalDateTime from, LocalDateTime to) {

    static final long MAX_DAYS = 31;

    //LocalDateTime holds years the timestamp of the database does not, and a short range out there would pass the rules
    //below and fail in the query, as a 500 - that is the upper bound. The lower one is no limit of the database, only of
    //sense: nothing was stored that long ago
    private static final int MIN_YEAR = 2000;
    private static final int MAX_YEAR = 9999;

    //each width divides a day, which is what makes a bucket start on the clock of the house
    private static final Duration EVENING = Duration.ofHours(12);
    private static final Duration EVENING_BUCKET = Duration.ofMinutes(1);
    private static final Duration SHORT_RANGE = Duration.ofDays(2);
    private static final Duration SHORT_RANGE_BUCKET = Duration.ofMinutes(5);
    private static final Duration MEDIUM_RANGE = Duration.ofDays(8);
    private static final Duration MEDIUM_RANGE_BUCKET = Duration.ofMinutes(30);
    private static final Duration LONG_RANGE_BUCKET = Duration.ofHours(2);

    HistoryRange {
        if (isOutsideTheCalendar(from) || isOutsideTheCalendar(to)) {
            throw new InvalidRangeException("from and to must be within the years " + MIN_YEAR + " to " + MAX_YEAR);
        }
        if (!from.isBefore(to)) {
            throw new InvalidRangeException("from must be before to");
        }
        if (isLongerThanLimit(from, to)) {
            throw new InvalidRangeException("The range must not be longer than " + MAX_DAYS + " days");
        }
    }

    //The width of the buckets: 720, 576, 384 and 372 points at most for a range that starts on a bucket, one more for one
    //that does not - its first bucket starts before "from". The length is counted on the wall clock, as the buckets are -
    //hence the fixed offset, not the zone of the house: two days across a clock change are two days here
    Duration bucket() {
        final Duration length = Duration.between(from.atOffset(ZoneOffset.UTC), to.atOffset(ZoneOffset.UTC));

        if (length.compareTo(EVENING) <= 0) {
            return EVENING_BUCKET;
        }
        if (length.compareTo(SHORT_RANGE) <= 0) {
            return SHORT_RANGE_BUCKET;
        }
        return length.compareTo(MEDIUM_RANGE) <= 0 ? MEDIUM_RANGE_BUCKET : LONG_RANGE_BUCKET;
    }

    private static boolean isOutsideTheCalendar(final LocalDateTime bound) {
        return bound.getYear() < MIN_YEAR || bound.getYear() > MAX_YEAR;
    }

    //Counted in calendar days on the local dates, with the time of day deciding a range of exactly the limit. Not
    //from.plusDays: the bounds come straight from the request, and adding to a date at the edge of what LocalDateTime
    //holds throws instead of answering 400
    private static boolean isLongerThanLimit(final LocalDateTime from, final LocalDateTime to) {
        final long days = to.toLocalDate().toEpochDay() - from.toLocalDate().toEpochDay();

        return days > MAX_DAYS || (days == MAX_DAYS && to.toLocalTime().isAfter(from.toLocalTime()));
    }
}
