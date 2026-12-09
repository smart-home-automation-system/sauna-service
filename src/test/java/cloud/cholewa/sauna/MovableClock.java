package cloud.cholewa.sauna;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

//the clock of the house in the tests: Europe/Warsaw, moved on by the test
public final class MovableClock extends Clock {

    private static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");

    private Instant now;

    public MovableClock(final Instant now) {
        this.now = now;
    }

    public void advance(final Duration duration) {
        now = now.plus(duration);
    }

    @Override
    public Instant instant() {
        return now;
    }

    @Override
    public ZoneId getZone() {
        return ZONE;
    }

    @Override
    public Clock withZone(final ZoneId zone) {
        throw new UnsupportedOperationException("the clock of the house has one zone");
    }
}
