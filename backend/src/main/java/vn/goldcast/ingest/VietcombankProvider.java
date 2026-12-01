package vn.goldcast.ingest;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import vn.goldcast.config.AppProperties;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/** Ty gia USD/VND theo ngay tu API ty gia cong khai cua Vietcombank. */
@Component
public class VietcombankProvider extends DailyFeedProvider {

    public static final String ID = "vietcombank";

    private final RestClient client;
    private final AppProperties properties;

    @Autowired
    public VietcombankProvider(RestClient priceFeedClient, AppProperties properties) {
        this(priceFeedClient, properties, Clock.system(ZoneId.of("Asia/Ho_Chi_Minh")));
    }

    VietcombankProvider(RestClient priceFeedClient, AppProperties properties, Clock clock) {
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
        return "Vietcombank";
    }

    @Override
    public String attribution() {
        return "Tỷ giá bán USD/VND của Vietcombank (vietcombank.com.vn)";
    }

    @Override
    public boolean enabled() {
        return properties.providers().vietcombank().enabled();
    }

    @Override
    protected List<ProviderQuote> fetchDay(List<String> instrumentCodes, LocalDate day) {
        if (!instrumentCodes.contains("USDVND")) {
            return List.of();
        }
        String body = utf8(client.get()
                .uri(URI.create(properties.providers().vietcombank().url().replace("{date}", day.toString())))
                .retrieve()
                .body(byte[].class));
        return VietcombankParser.parse(body, day, "USDVND");
    }
}
