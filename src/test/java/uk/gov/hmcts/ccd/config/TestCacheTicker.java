package uk.gov.hmcts.ccd.config;

import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.boot.test.context.TestConfiguration;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

@TestConfiguration(proxyBeanMethods = false)
public class TestCacheTicker implements Ticker {
    private final AtomicLong elapsedNanos = new AtomicLong();

    public void advance(Duration duration) {
        elapsedNanos.addAndGet(duration.toNanos());
    }

    @Override
    public long read() {
        return elapsedNanos.get();
    }
}
