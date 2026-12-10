package cloud.cholewa.sauna.history;

import cloud.cholewa.sauna.error.InvalidRangeException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

//The range of the history of the cabin and its buckets (HAS-592)
class HistoryRangeTest {

    private static final LocalDateTime FROM = LocalDateTime.of(2026, 12, 9, 18, 0);

    @ParameterizedTest
    @CsvSource({
        "PT1M, 60",
        "PT12H, 60",
        "PT12H1M, 300",
        "P2D, 300",
        "P2DT1M, 1800",
        "P8D, 1800",
        "P8DT1M, 7200",
        "P31D, 7200"
    })
    void should_choose_the_bucket_by_the_length_of_the_range(final Duration length, final long bucketSeconds) {
        assertThat(new HistoryRange(FROM, FROM.plus(length)).bucket()).hasSeconds(bucketSeconds);
    }

    @Test
    void should_refuse_a_range_that_does_not_go_forward() {
        assertThatThrownBy(() -> new HistoryRange(FROM, FROM))
            .isInstanceOf(InvalidRangeException.class)
            .hasMessage("from must be before to");
    }

    @Test
    void should_refuse_a_range_longer_than_thirty_one_days() {
        final LocalDateTime to = FROM.plusDays(31).plusSeconds(1);

        assertThatThrownBy(() -> new HistoryRange(FROM, to))
            .isInstanceOf(InvalidRangeException.class)
            .hasMessage("The range must not be longer than 31 days");
    }

    //a bound the timestamp of the database does not hold is a 400, not a 500 of the query
    @Test
    void should_refuse_a_bound_outside_the_calendar_of_the_database() {
        assertThatThrownBy(() -> new HistoryRange(LocalDateTime.MIN, FROM))
            .isInstanceOf(InvalidRangeException.class)
            .hasMessage("from and to must be within the years 2000 to 9999");
        assertThatThrownBy(() -> new HistoryRange(FROM, LocalDateTime.MAX))
            .isInstanceOf(InvalidRangeException.class);
    }
}
