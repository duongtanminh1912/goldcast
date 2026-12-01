package vn.goldcast.ingest;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

/**
 * Doc {@code currencies/usd.json} cua fawazahmed0/exchange-api: {@code {"date": "...",
 * "usd": {"xau": 0.000273, ...}}}. {@code usd.xau} la so ounce vang mua duoc bang 1 USD,
 * nen gia USD/oz la nghich dao cua no.
 */
public final class CurrencyApiParser {

    /** Gia USD/oz ngoai khoang nay la loi du lieu, khong phai thi truong. */
    static final long MIN_USD_PER_OUNCE = 100;
    static final long MAX_USD_PER_OUNCE = 100_000;

    private CurrencyApiParser() {}

    public static List<ProviderQuote> parse(String body, LocalDate day, String instrumentCode) {
        JsonNode root = FeedJson.read(body);
        if (root == null || !day.toString().equals(root.path("date").asText())) {
            return List.of();
        }
        BigDecimal ouncesPerUsd = FeedJson.positive(root.path("usd").path("xau"));
        if (ouncesPerUsd == null) {
            return List.of();
        }
        BigDecimal usdPerOunce = BigDecimal.ONE.divide(ouncesPerUsd, 4, RoundingMode.HALF_UP);
        if (!FeedJson.within(usdPerOunce, MIN_USD_PER_OUNCE, MAX_USD_PER_OUNCE)) {
            return List.of();
        }
        return List.of(ProviderQuote.single(instrumentCode, day, usdPerOunce));
    }
}
