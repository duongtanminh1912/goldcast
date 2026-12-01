package vn.goldcast.ingest;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import vn.goldcast.config.AppProperties;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Gia vang the gioi XAU/USD theo ngay tu fawazahmed0/exchange-api (CDN jsDelivr, du phong
 * Cloudflare Pages). Khong can khoa API; moi ngay la mot file JSON tinh.
 */
@Component
public class CurrencyApiProvider extends DailyFeedProvider {

    public static final String ID = "currency-api";
    /** Ngay dau tien bo du lieu co tren CDN. */
    static final LocalDate FIRST_AVAILABLE = LocalDate.of(2024, 3, 2);

    private final RestClient client;
    private final AppProperties properties;

    @Autowired
    public CurrencyApiProvider(RestClient priceFeedClient, AppProperties properties) {
        // Bo du lieu dat ten theo ngay UTC.
        this(priceFeedClient, properties, Clock.system(ZoneOffset.UTC));
    }

    CurrencyApiProvider(RestClient priceFeedClient, AppProperties properties, Clock clock) {
        super(clock, properties.providers().backfillRequestsPerRun(), properties.providers().refreshDays());
        this.client = priceFeedClient;
        this.properties = properties;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Currency API";
    }

    @Override
    public String attribution() {
        return "Giá XAU/USD theo ngày từ fawazahmed0/exchange-api (jsDelivr)";
    }

    @Override
    public boolean enabled() {
        return properties.providers().currencyApi().enabled();
    }

    @Override
    protected LocalDate firstAvailable() {
        return FIRST_AVAILABLE;
    }

    @Override
    protected List<ProviderQuote> fetchDay(List<String> instrumentCodes, LocalDate day) {
        if (!instrumentCodes.contains("XAUUSD")) {
            return List.of();
        }
        RuntimeException last = null;
        boolean notPublished = false;
        for (String template : properties.providers().currencyApi().urls()) {
            try {
                String body = utf8(client.get()
                        .uri(URI.create(template.replace("{date}", day.toString())))
                        .retrieve()
                        .body(byte[].class));
                List<ProviderQuote> quotes = CurrencyApiParser.parse(body, day, "XAUUSD");
                if (!quotes.isEmpty()) {
                    return quotes;
                }
            } catch (HttpClientErrorException.NotFound ex) {
                // Ngay chua duoc xuat ban (hoac truoc FIRST_AVAILABLE): khong phai loi.
                notPublished = true;
            } catch (RuntimeException ex) {
                last = ex;
            }
        }
        if (last != null && !notPublished) {
            throw last;
        }
        return List.of();
    }
}
