package vn.goldcast.ingest;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Mau JSON theo dung cau truc phan hoi that cua ba nguon (thang 11/2026). */
class FeedParsersTest {
    private static final LocalDate DAY = LocalDate.of(2026, 11, 20);

    private static final String CURRENCY = """
            {"date":"2026-11-20","usd":{"vnd":25883.1,"xau":0.000273591}}""";

    private static final String VCB = """
            {"Count":2,"Date":"2026-11-20T00:00:00","UpdatedDate":"2026-11-20T23:00:00+07:00","Data":[
             {"currencyName":"EURO","currencyCode":"EUR","cash":"29000.00","transfer":"29100.00","sell":"30300.00"},
             {"currencyName":"US DOLLAR","currencyCode":"USD","cash":"25620.00","transfer":"25650.00","sell":"26030.00"}]}""";

    private static final String PNJ = """
            {"locations":[
             {"name":"TPHCM","gold_type":[
               {"name":"PNJ","data":[{"gia_ban":"133.400","gia_mua":"127.800","updated_at":"20/11/2026 07:59:02"},
                                     {"gia_ban":"132.000","gia_mua":"127.800","updated_at":"20/11/2026 08:00:02"}]},
               {"name":"SJC","data":[{"gia_ban":"134.200","gia_mua":"131.200","updated_at":"20/11/2026 15:35:22"},
                                     {"gia_ban":"136.200","gia_mua":"133.200","updated_at":"20/11/2026 08:00:02"}]}]},
             {"name":"Hà Nội","gold_type":[
               {"name":"SJC","data":[{"gia_ban":"134.300","gia_mua":"131.300","updated_at":"20/11/2026 15:35:22"}]}]},
             {"name":"Đà Nẵng","gold_type":[
               {"name":"SJC","data":[{"gia_ban":"999.000","gia_mua":"1.000","updated_at":"20/11/2026 15:35:22"}]}]}]}""";

    private static final List<String> VN = List.of("SJC_HCM", "SJC_HN", "SJC_RING");

    private static Map<String, ProviderQuote> byCode(List<ProviderQuote> quotes) {
        return quotes.stream().collect(Collectors.toMap(ProviderQuote::instrumentCode, Function.identity()));
    }

    private static BigDecimal vnd(long value) {
        return BigDecimal.valueOf(value);
    }

    @Test
    void currencyApiInvertsOuncesPerDollar() {
        ProviderQuote quote = CurrencyApiParser.parse(CURRENCY, DAY, "XAUUSD").getFirst();
        assertEquals(DAY, quote.observedOn());
        assertEquals(0, new BigDecimal("3655.0910").compareTo(quote.close()));
    }

    @Test
    void currencyApiRejectsAnotherDayOrNonsense() {
        assertTrue(CurrencyApiParser.parse(CURRENCY, DAY.plusDays(1), "XAUUSD").isEmpty(),
                "mot nguon lo tham so ngay khong duoc gan gia hom nay cho ngay cu");
        assertTrue(CurrencyApiParser.parse("{\"date\":\"2026-11-20\",\"usd\":{\"xau\":0.5}}", DAY, "XAUUSD").isEmpty());
        assertTrue(CurrencyApiParser.parse("{\"date\":\"2026-11-20\",\"usd\":{}}", DAY, "XAUUSD").isEmpty());
        assertTrue(CurrencyApiParser.parse("<html>blocked</html>", DAY, "XAUUSD").isEmpty());
        assertTrue(CurrencyApiParser.parse(null, DAY, "XAUUSD").isEmpty());
    }

    @Test
    void vietcombankUsesTheSellRateAsClose() {
        ProviderQuote quote = VietcombankParser.parse(VCB, DAY, "USDVND").getFirst();
        assertEquals(0, vnd(26030).compareTo(quote.close()));
        assertEquals(0, vnd(25650).compareTo(quote.buy()));
        assertEquals(0, vnd(26030).compareTo(quote.sell()));
    }

    @Test
    void vietcombankRejectsAnotherDayAndAbsurdRates() {
        assertTrue(VietcombankParser.parse(VCB, DAY.minusDays(1), "USDVND").isEmpty());
        assertTrue(VietcombankParser.parse(VCB.replace("\"26030.00\"", "\"26.03\""), DAY, "USDVND").isEmpty());
        assertTrue(VietcombankParser.parse(VCB.replace("\"USD\"", "\"JPY\""), DAY, "USDVND").isEmpty());
        assertTrue(VietcombankParser.parse("", DAY, "USDVND").isEmpty());
    }

    @Test
    void pnjTakesTheLastUpdateOfTheDayPerSeries() {
        Map<String, ProviderQuote> quotes = byCode(PnjHistoryParser.parse(PNJ, DAY, VN));
        assertEquals(VN.stream().sorted().toList(), quotes.keySet().stream().sorted().toList());
        // Lan cap nhat 15:35 dung sau trong JSON nhung moi hon: phai thang.
        assertEquals(0, vnd(134_200_000).compareTo(quotes.get("SJC_HCM").sell()));
        assertEquals(0, vnd(131_200_000).compareTo(quotes.get("SJC_HCM").buy()));
        assertEquals(0, vnd(134_300_000).compareTo(quotes.get("SJC_HN").close()));
        assertEquals(0, vnd(132_000_000).compareTo(quotes.get("SJC_RING").close()));
    }

    @Test
    void pnjOnlyReturnsRequestedSeriesAndTheRequestedDay() {
        assertEquals(List.of("SJC_HN"),
                PnjHistoryParser.parse(PNJ, DAY, List.of("SJC_HN")).stream().map(ProviderQuote::instrumentCode).toList());
        assertTrue(PnjHistoryParser.parse(PNJ, DAY.minusDays(1), VN).isEmpty());
        assertTrue(PnjHistoryParser.parse("{\"locations\":[{\"name\":\"TPHCM\",\"gold_type\":[]}]}", DAY, VN).isEmpty());
        assertEquals(3, PnjHistoryParser.parse("{\"data\":" + PNJ + "}", DAY, VN).size(), "dang boc trong data van doc duoc");
        assertTrue(PnjHistoryParser.parse("{\"errors\":{}}", DAY, VN).isEmpty());
    }

    @Test
    void pnjRealResponseYieldsAllThreeSeries() throws IOException {
        String body;
        try (InputStream in = getClass().getResourceAsStream("/feeds/pnj-20261127.json")) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Map<String, ProviderQuote> quotes = byCode(PnjHistoryParser.parse(body, LocalDate.of(2026, 11, 27), VN));
        assertEquals(VN.stream().sorted().toList(), quotes.keySet().stream().sorted().toList());
        for (ProviderQuote quote : quotes.values()) {
            assertTrue(quote.buy().compareTo(quote.sell()) <= 0);
            assertTrue(quote.sell().compareTo(vnd(100_000_000)) > 0, quote.toString());
        }
    }

    @Test
    void pnjPriceUnitsAndSanity() {
        assertAll(
                () -> assertEquals(0, vnd(136_200_000).compareTo(PnjHistoryParser.vndPerTael("136.200"))),
                () -> assertEquals(0, vnd(68_950_000).compareTo(PnjHistoryParser.vndPerTael("68.950"))),
                () -> assertNull(PnjHistoryParser.vndPerTael("")),
                () -> assertNull(PnjHistoryParser.vndPerTael("1.000")),
                () -> assertNull(PnjHistoryParser.vndPerTael("abc")),
                () -> assertNull(PnjHistoryParser.vndPerTael(null)));
    }

    @Test
    void placeNamesMatchWithOrWithoutDiacritics() {
        assertEquals("hanoi", FeedJson.fold("Hà Nội"));
        assertEquals("hanoi", FeedJson.fold("HA NOI"));
        assertEquals("tphcm", FeedJson.fold("TP.HCM"));
    }
}
