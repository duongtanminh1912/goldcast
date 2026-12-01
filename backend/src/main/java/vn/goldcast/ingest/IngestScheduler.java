package vn.goldcast.ingest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.goldcast.config.AppProperties;

/**
 * Drives {@link IngestService} on a schedule and once at startup.
 *
 * <p>IngestService guards the whole transaction against overlapping manual,
 * scheduled and startup calls. The startup run blocks readiness only when synthetic
 * seeding is on (dev, G2); in production it runs in the background.
 */
@Component
public class IngestScheduler {

    private static final Logger log = LoggerFactory.getLogger(IngestScheduler.class);

    private final IngestService ingestService;
    private final AppProperties properties;

    public IngestScheduler(IngestService ingestService, AppProperties properties) {
        this.ingestService = ingestService;
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        if (!properties.ingest().enabled() || !properties.ingest().runOnStartup()) {
            log.info("Bỏ qua ingest lúc khởi động (enabled={}, runOnStartup={})",
                    properties.ingest().enabled(), properties.ingest().runOnStartup());
            return;
        }
        if (properties.ingest().seedOnEmpty()) {
            // Dev va G2: du lieu mau phai co truoc khi readiness bao san sang (G2 smoke dua vao do).
            trigger("khởi động");
            return;
        }
        // Production: nguon theo ngay co the ton nhieu request hoac timeout. Readiness (va ngan
        // sach deploy) khong duoc phu thuoc mang ngoai, nen chay o luong nen.
        Thread worker = new Thread(() -> trigger("khởi động"), "ingest-startup");
        worker.setDaemon(true);
        worker.start();
    }

    @Scheduled(cron = "${app.ingest.cron}")
    public void onSchedule() {
        if (!properties.ingest().enabled()) {
            return;
        }
        trigger("lịch định kỳ");
    }

    private void trigger(String reason) {
        try {
            log.info("Bắt đầu ingest ({})", reason);
            ingestService.run();
        } catch (IngestAlreadyRunningException ex) {
            log.info("Bỏ qua ingest ({}): một lượt khác đang chạy", reason);
        } catch (RuntimeException ex) {
            // Never let a scheduled task die from an upstream problem.
            log.error("Ingest thất bại ({}): {}", reason, ex.getMessage(), ex);
        }
    }
}
