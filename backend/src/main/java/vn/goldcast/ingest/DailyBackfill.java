package vn.goldcast.ingest;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Chon nhung ngay can hoi mot nguon chi tra du lieu theo tung ngay.
 *
 * <p>Ham thuan, khong I/O: ngay moi nhat truoc de trang web co gia hien tai ngay tu lan
 * chay dau, roi lui dan ve qua khu. Bo qua thu Bay/Chu nhat nhu {@code TradingCalendar}.
 * Vai ngay gan nhat luon hoi lai vi dai ly sua gia trong ngay. Ngay cu hon ma moi chuoi
 * deu da co thi bo qua, nen sau khi nap du lich su moi lan chay chi ton vai request.
 */
public final class DailyBackfill {

    private DailyBackfill() {}

    /**
     * @param today        ngay hien tai theo mui gio cua nguon
     * @param earliest     ngay cu nhat duoc phep hoi
     * @param stored       cac ngay da co du lieu that, moi phan tu la mot chuoi
     * @param knownEmpty   ngay cu da hoi va nguon khong co du lieu (ngay le)
     * @param refreshDays  so ngay lich gan nhat luon hoi lai
     * @param maxRequests  tran so ngay cho mot lan chay
     */
    public static List<LocalDate> plan(LocalDate today, LocalDate earliest, Collection<Set<LocalDate>> stored,
                                       Set<LocalDate> knownEmpty, int refreshDays, int maxRequests) {
        List<LocalDate> days = new ArrayList<>();
        LocalDate refreshFrom = today.minusDays(Math.max(refreshDays, 0) - 1L);
        for (LocalDate day = today; !day.isBefore(earliest) && days.size() < maxRequests; day = day.minusDays(1)) {
            if (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
                continue;
            }
            if (!day.isBefore(refreshFrom)) {
                days.add(day);
                continue;
            }
            if (knownEmpty.contains(day)) {
                continue;
            }
            LocalDate candidate = day;
            boolean missing = stored.isEmpty() || stored.stream().anyMatch(dates -> !dates.contains(candidate));
            if (missing) {
                days.add(day);
            }
        }
        return days;
    }
}
