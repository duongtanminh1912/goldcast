package vn.goldcast.ingest;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Doc API ty gia Vietcombank: {@code {"Date": "2026-11-27T00:00:00", "Data": [{"currencyCode":
 * "USD", "cash": "...", "transfer": "...", "sell": "..."}]}}.
 *
 * <p>Gia dong cua la gia ban: day la ty gia thuong dung de quy doi gia vang the gioi sang
 * VND. Gia mua chuyen khoan giu o cot buy.
 */
public final class VietcombankParser {

    static final long MIN_VND_PER_USD = 10_000;
    static final long MAX_VND_PER_USD = 100_000;

    private VietcombankParser() {}

    public static List<ProviderQuote> parse(String body, LocalDate day, String instrumentCode) {
        JsonNode root = FeedJson.read(body);
        if (root == null || !root.path("Date").asText().startsWith(day.toString())) {
            return List.of();
        }
        for (JsonNode row : root.path("Data")) {
            if (!"USD".equalsIgnoreCase(row.path("currencyCode").asText())) {
                continue;
            }
            BigDecimal buy = FeedJson.positive(row.path("transfer"));
            BigDecimal sell = FeedJson.positive(row.path("sell"));
            if (!FeedJson.within(sell, MIN_VND_PER_USD, MAX_VND_PER_USD)) {
                return List.of();
            }
            if (!FeedJson.within(buy, MIN_VND_PER_USD, MAX_VND_PER_USD) || buy.compareTo(sell) > 0) {
                buy = null;
            }
            return List.of(new ProviderQuote(instrumentCode, day, sell, buy, sell));
        }
        return List.of();
    }
}
