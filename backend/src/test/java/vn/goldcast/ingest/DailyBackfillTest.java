package vn.goldcast.ingest;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class DailyBackfillTest {
    /** Thu Ba. */
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);
    private static final LocalDate EARLIEST = LocalDate.of(2026, 11, 20);

    private static LocalDate d(int month, int day) {
        return LocalDate.of(2026, month, day);
    }

    private static Set<LocalDate> weekdaysFrom(LocalDate from) {
        return Stream.iterate(from, day -> !day.isAfter(TODAY), day -> day.plusDays(1))
                .filter(day -> day.getDayOfWeek().getValue() < 6)
                .collect(Collectors.toSet());
    }

    @Test
    void emptySeriesAsksForEveryWeekdayNewestFirst() {
        assertEquals(List.of(d(12, 1), d(11, 30), d(11, 27), d(11, 26), d(11, 25), d(11, 24), d(11, 23), d(11, 20)),
                DailyBackfill.plan(TODAY, EARLIEST, List.of(Set.of()), Set.of(), 3, 100));
    }

    @Test
    void storedHistoryOnlyRefreshesTheLastFewDays() {
        Set<LocalDate> all = weekdaysFrom(EARLIEST);
        // refreshDays = 3: 29/11 (CN), 30/11, 01/12; Chu nhat bi bo.
        assertEquals(List.of(d(12, 1), d(11, 30)),
                DailyBackfill.plan(TODAY, EARLIEST, List.of(all), Set.of(), 3, 100));
    }

    @Test
    void aDayMissingFromAnySeriesIsAskedAgain() {
        Set<LocalDate> full = weekdaysFrom(EARLIEST);
        Set<LocalDate> gap = full.stream().filter(day -> !day.equals(d(11, 24))).collect(Collectors.toSet());
        assertEquals(List.of(d(12, 1), d(11, 30), d(11, 24)),
                DailyBackfill.plan(TODAY, EARLIEST, List.of(full, gap), Set.of(), 3, 100));
    }

    @Test
    void knownEmptyDaysAreSkippedButRecentDaysAreAlwaysAsked() {
        Set<LocalDate> empty = Set.of(d(11, 24), d(12, 1));
        List<LocalDate> plan = DailyBackfill.plan(TODAY, EARLIEST, List.of(Set.of()), empty, 3, 100);
        assertFalse(plan.contains(d(11, 24)));
        assertTrue(plan.contains(d(12, 1)));
    }

    @Test
    void theRequestCapKeepsTheNewestDays() {
        assertEquals(List.of(d(12, 1), d(11, 30), d(11, 27)),
                DailyBackfill.plan(TODAY, EARLIEST, List.of(Set.of()), Set.of(), 3, 3));
    }

    @Test
    void nothingBeforeTheEarliestDay() {
        assertEquals(List.of(), DailyBackfill.plan(TODAY, TODAY.plusDays(1), List.of(Set.of()), Set.of(), 3, 100));
        assertEquals(List.of(d(12, 1)), DailyBackfill.plan(TODAY, TODAY, List.of(Set.of()), Set.of(), 3, 100));
    }
}
