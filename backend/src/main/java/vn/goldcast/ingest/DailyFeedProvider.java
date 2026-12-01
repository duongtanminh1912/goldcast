package vn.goldcast.ingest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Khung chung cho nguon chi tra du lieu theo tung ngay (mot request cho mot ngay).
 *
 * <p>{@link DailyBackfill} chon ngay can hoi; lop con chi lo mot ngay. Ba loi lien tiep
 * thi dung lan chay nay, de nguon sap khong giu ingest qua nhieu lan timeout.
 */
public abstract class DailyFeedProvider implements PriceProvider {

    static final int MAX_CONSECUTIVE_FAILURES = 3;

    private final Logger log = LoggerFactory.getLogger(getClass());
    private final Clock clock;
    private final int maxRequestsPerRun;
    private final int refreshDays;
    /** Ngay cu nguon khong co du lieu (ngay le). Chi trong bo nho: khoi dong lai thi hoi lai mot lan. */
    private final Set<LocalDate> knownEmpty = ConcurrentHashMap.newKeySet();

    protected DailyFeedProvider(Clock clock, int maxRequestsPerRun, int refreshDays) {
        this.clock = clock;
        this.maxRequestsPerRun = maxRequestsPerRun;
        this.refreshDays = refreshDays;
    }

    /** Ngay cu nhat nguon co du lieu; {@code null} neu khong gioi han. */
    protected LocalDate firstAvailable() {
        return null;
    }

    /** JSON mac dinh la UTF-8; nguon khong khai charset thi Spring se doc nham "Hà Nội". */
    protected static String utf8(byte[] body) {
        return body == null ? null : new String(body, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Lay du lieu cua mot ngay. Nem loi khi khong goi duoc nguon; tra rong khi ngay do khong co gia. */
    protected abstract List<ProviderQuote> fetchDay(List<String> instrumentCodes, LocalDate day) throws Exception;

    @Override
    public List<ProviderQuote> fetch(List<String> instrumentCodes, int maxHistoryDays,
                                     Map<String, Set<LocalDate>> storedDates) {
        LocalDate today = LocalDate.now(clock);
        LocalDate earliest = today.minusDays(maxHistoryDays);
        LocalDate first = firstAvailable();
        if (first != null && first.isAfter(earliest)) {
            earliest = first;
        }
        List<Set<LocalDate>> stored = instrumentCodes.stream()
                .map(code -> storedDates.getOrDefault(code.toUpperCase(), Set.of()))
                .toList();
        List<LocalDate> days = DailyBackfill.plan(today, earliest, stored, knownEmpty, refreshDays, maxRequestsPerRun);
        LocalDate refreshFrom = today.minusDays(refreshDays - 1L);

        List<ProviderQuote> out = new ArrayList<>();
        int failures = 0;
        for (LocalDate day : days) {
            try {
                List<ProviderQuote> quotes = fetchDay(instrumentCodes, day);
                if (quotes.isEmpty() && day.isBefore(refreshFrom)) {
                    knownEmpty.add(day);
                }
                out.addAll(quotes);
                failures = 0;
            } catch (Exception ex) {
                failures++;
                log.warn("{} ngay {}: {}", id(), day, ex.getMessage());
                if (failures >= MAX_CONSECUTIVE_FAILURES) {
                    log.warn("{}: {} loi lien tiep, dung lan chay nay", id(), failures);
                    break;
                }
            }
        }
        log.info("{}: hoi {} ngay, nhan {} quan sat", id(), days.size(), out.size());
        return out;
    }
}
