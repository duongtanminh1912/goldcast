package vn.goldcast.ingest;

import org.junit.jupiter.api.Test;
import vn.goldcast.config.AppProperties;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Ingest luc khoi dong chi chan readiness khi can du lieu mau (seed bat). */
class IngestSchedulerTest {

    private static AppProperties properties(boolean seedOnEmpty) {
        return new AppProperties(null,
                new AppProperties.Ingest(true, seedOnEmpty, "0 7 * * * *", true, 1200, 20), null, null);
    }

    @Test
    void productionStartupDoesNotWaitForTheNetwork() throws Exception {
        IngestService service = mock(IngestService.class);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        when(service.run()).thenAnswer(call -> {
            started.countDown();
            release.await(10, TimeUnit.SECONDS);
            return null;
        });
        long begin = System.nanoTime();
        new IngestScheduler(service, properties(false)).onStartup();
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin) < 2000,
                "readiness khong duoc cho nguon ngoai");
        assertTrue(started.await(5, TimeUnit.SECONDS), "ingest van phai chay o luong nen");
        release.countDown();
    }

    @Test
    void seededStartupFinishesBeforeReturning() {
        IngestService service = mock(IngestService.class);
        new IngestScheduler(service, properties(true)).onStartup();
        verify(service, times(1)).run();
    }
}
