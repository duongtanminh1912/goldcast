package vn.goldcast.ingest;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Doc lich su gia trong ngay cua PNJ: {@code {"locations": [{"name": "TPHCM",
 * "gold_type": [{"name": "SJC", "data": [{"gia_mua": "131.200", "gia_ban": "134.200",
 * "updated_at": "20/11/2026 08:35:22"}]}]}]}}.
 *
 * <p>Gia tinh bang nghin dong moi luong, dau cham la phan cach hang nghin. Moi ngay co
 * nhieu lan cap nhat; gia cua ngay la lan cap nhat cuoi cung trong chinh ngay do.
 */
public final class PnjHistoryParser {

    /** (dia diem da bo dau, loai vang) -> ma chuoi. */
    static final Map<String, String> SERIES = Map.of(
            "tphcm|SJC", "SJC_HCM",
            "hanoi|SJC", "SJC_HN",
            "tphcm|PNJ", "SJC_RING");

    static final long MIN_VND_PER_TAEL = 10_000_000L;
    static final long MAX_VND_PER_TAEL = 1_000_000_000L;
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
    private static final DateTimeFormatter UPDATED_AT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");

    private PnjHistoryParser() {}

    public static List<ProviderQuote> parse(String body, LocalDate day, List<String> instrumentCodes) {
        JsonNode root = FeedJson.read(body);
        if (root == null) {
            return List.of();
        }
        // Phan hoi that dat "locations" o goc; chap nhan ca dang boc trong "data".
        JsonNode locations = root.has("locations") ? root.path("locations") : root.path("data").path("locations");
        List<ProviderQuote> out = new ArrayList<>();
        for (JsonNode location : locations) {
            String place = FeedJson.fold(location.path("name").asText());
            for (JsonNode type : location.path("gold_type")) {
                String code = SERIES.get(place + "|" + type.path("name").asText().trim().toUpperCase());
                if (code == null || !instrumentCodes.contains(code)) {
                    continue;
                }
                ProviderQuote quote = lastOfDay(code, day, type.path("data"));
                if (quote != null) {
                    out.add(quote);
                }
            }
        }
        return out;
    }

    private static ProviderQuote lastOfDay(String code, LocalDate day, JsonNode updates) {
        LocalDateTime latest = null;
        ProviderQuote quote = null;
        for (JsonNode update : updates) {
            LocalDateTime at;
            try {
                at = LocalDateTime.parse(update.path("updated_at").asText().trim(), UPDATED_AT);
            } catch (DateTimeParseException ex) {
                continue;
            }
            if (!at.toLocalDate().equals(day) || (latest != null && !at.isAfter(latest))) {
                continue;
            }
            BigDecimal buy = vndPerTael(update.path("gia_mua").asText());
            BigDecimal sell = vndPerTael(update.path("gia_ban").asText());
            if (sell == null || buy == null || buy.compareTo(sell) > 0) {
                continue;
            }
            latest = at;
            quote = ProviderQuote.twoWay(code, day, buy, sell);
        }
        return quote;
    }

    /** "134.200" (nghin dong, dau cham phan cach) -> 134 200 000 dong; {@code null} neu vo ly. */
    static BigDecimal vndPerTael(String text) {
        if (text == null) {
            return null;
        }
        String digits = text.trim().replace(".", "").replace(",", "");
        if (!digits.matches("[0-9]{1,9}")) {
            return null;
        }
        BigDecimal value = new BigDecimal(digits).multiply(THOUSAND);
        return FeedJson.within(value, MIN_VND_PER_TAEL, MAX_VND_PER_TAEL) ? value : null;
    }
}
