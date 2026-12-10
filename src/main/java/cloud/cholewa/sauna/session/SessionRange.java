package cloud.cholewa.sauna.session;

import cloud.cholewa.sauna.error.InvalidRangeException;

import java.time.LocalDateTime;

/**
 * The range the sessions of the sauna are read for (HAS-593): from before to, within the years 2000 to 9999 (the
 * timestamp of the database), at most {@link #MAX_DAYS} days - a year of sessions is a few hundred rows. Outside the
 * rules 400 {@code INVALID_RANGE}, as the history answers it.
 */
record SessionRange(LocalDateTime from, LocalDateTime to) {

    static final long MAX_DAYS = 366;

    private static final int MIN_YEAR = 2000;
    private static final int MAX_YEAR = 9999;

    SessionRange {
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

    private static boolean isOutsideTheCalendar(final LocalDateTime bound) {
        return bound.getYear() < MIN_YEAR || bound.getYear() > MAX_YEAR;
    }

    //counted in calendar days on the local dates, the time of day deciding a range of exactly the limit
    private static boolean isLongerThanLimit(final LocalDateTime from, final LocalDateTime to) {
        final long days = to.toLocalDate().toEpochDay() - from.toLocalDate().toEpochDay();

        return days > MAX_DAYS || (days == MAX_DAYS && to.toLocalTime().isAfter(from.toLocalTime()));
    }
}
