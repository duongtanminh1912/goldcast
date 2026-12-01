package vn.goldcast.ingest;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import vn.goldcast.config.AppProperties;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Gia vang trong nuoc theo ngay do PNJ niem yet: vang mieng SJC tai TP.HCM va Ha Noi, va
 * vang PNJ 999.9. Mot request tra ca cac dia diem nen ca ba chuoi chung mot lan hoi.
 */
@Component
public class PnjGoldProvider extends DailyFeedProvider {

    public static final String ID = "pnj";
    private static final DateTimeFormatter DATE = DateTimeFormatter.BASIC_ISO_DATE;

    private final RestClient client;
    private final AppProperties properties;

    @Autowired
    public PnjGoldProvider(RestClient priceFeedClient, AppProperties properties) {
        this(priceFeedClient, properties, Clock.system(ZoneId.of("Asia/Ho_Chi_Minh")));
    }

    PnjGoldProvider(RestClient priceFeedClient, AppProperties properties, Clock clock) {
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
        return "PNJ";
    }

    @Override
    public String attribution() {
        return "Giá vàng miếng SJC và vàng PNJ 999.9 do PNJ niêm yết (pnj.com.vn)";
    }

    @Override
    public boolean enabled() {
        return properties.providers().pnj().enabled();
    }

    @Override
    protected List<ProviderQuote> fetchDay(List<String> instrumentCodes, LocalDate day) {
        String body = utf8(client.get()
                .uri(URI.create(properties.providers().pnj().url().replace("{date}", day.format(DATE))))
                .retrieve()
                .body(byte[].class));
        return PnjHistoryParser.parse(body, day, instrumentCodes);
    }
}
