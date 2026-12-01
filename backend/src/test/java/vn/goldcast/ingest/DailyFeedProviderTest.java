package vn.goldcast.ingest;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class DailyFeedProviderTest {
    /** Thu Ba. */
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);
    private static final Clock CLOCK = Clock.fixed(TODAY.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC);

    /** Nguon gia lap: ghi lai ngay duoc hoi, tra loi theo ham cho truoc. */
    private static final class FakeFeed extends DailyFeedProvider {
        final List<LocalDate> asked = new ArrayList<>();
        Function<LocalDate, List<ProviderQuote>> answer;

        FakeFeed(Function<LocalDate, List<ProviderQuote>> answer) {
            super(CLOCK, 10, 3);
            this.answer = answer;
        }

        @Override protected List<ProviderQuote> fetchDay(List<String> codes, LocalDate day) {
            asked.add(day);
            return answer.apply(day);
        }

        @Override public String id() { return "fake"; }
        @Override public String displayName() { return "Fake"; }
        @Override public String attribution() { return "test"; }
        @Override public boolean enabled() { return true; }
    }

    private static List<ProviderQuote> quote(LocalDate day) {
        return List.of(ProviderQuote.single("XAUUSD", day, BigDecimal.TEN));
    }

    @Test
    void threeConsecutiveFailuresStopTheRun() {
        FakeFeed feed = new FakeFeed(day -> { throw new IllegalStateException("upstream down"); });
        assertTrue(feed.fetch(List.of("XAUUSD"), 30, Map.of()).isEmpty());
        assertEquals(DailyFeedProvider.MAX_CONSECUTIVE_FAILURES, feed.asked.size(),
                "nguon sap khong duoc giu ingest qua 3 lan timeout");
    }

    @Test
    void aSuccessResetsTheFailureCount() {
        FakeFeed feed = new FakeFeed(day -> {
            if (day.getDayOfMonth() % 2 == 0) {
                throw new IllegalStateException("flaky");
            }
            return quote(day);
        });
        feed.fetch(List.of("XAUUSD"), 30, Map.of());
        assertEquals(10, feed.asked.size());
    }

    @Test
    void anOldDayWithoutDataIsNotAskedAgain() {
        LocalDate holiday = LocalDate.of(2026, 11, 20);
        FakeFeed feed = new FakeFeed(day -> day.equals(holiday) ? List.of() : quote(day));
        feed.fetch(List.of("XAUUSD"), 12, Map.of());
        assertTrue(feed.asked.contains(holiday));
        feed.asked.clear();
        feed.fetch(List.of("XAUUSD"), 12, Map.of("XAUUSD", Set.of()));
        assertFalse(feed.asked.contains(holiday));
    }

    @Test
    void storedDaysAreNotAskedAgain() {
        FakeFeed feed = new FakeFeed(DailyFeedProviderTest::quote);
        Set<LocalDate> stored = Set.of(LocalDate.of(2026, 11, 27), LocalDate.of(2026, 11, 26));
        feed.fetch(List.of("XAUUSD"), 7, Map.of("XAUUSD", stored));
        assertEquals(List.of(TODAY, LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 24)),
                feed.asked);
    }
}
