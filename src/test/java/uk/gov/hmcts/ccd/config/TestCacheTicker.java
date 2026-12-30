package uk.gov.hmcts.ccd.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

@TestConfiguration(proxyBeanMethods = false)
public class TestCacheTicker implements Ticker {
    private final AtomicLong elapsedNanos = new AtomicLong();

    @Bean
    SmartInitializingSingleton useTestTickerForExpiryCaches(CacheManager cacheManager) {
        return () -> {
            var manager = (CaffeineCacheManager) cacheManager;
            for (String name : List.of("jurisdictionCache", "caseTypeDefinitionLatestVersionCache",
                "caseRolesCache", "systemUserTokenCache")) {
                var cache = (CaffeineCache) Objects.requireNonNull(manager.getCache(name));
                var policy = cache.getNativeCache().policy();
                var builder = Caffeine.newBuilder().ticker(this);
                policy.expireAfterWrite().ifPresent(expiry -> builder.expireAfterWrite(expiry.getExpiresAfter()));
                policy.expireAfterAccess().ifPresent(expiry -> builder.expireAfterAccess(expiry.getExpiresAfter()));
                policy.eviction().ifPresent(eviction -> builder.maximumSize(eviction.getMaximum()));
                if (policy.isRecordingStats()) {
                    builder.recordStats();
                }
                manager.registerCustomCache(name, builder.build());
            }
        };
    }

    public void advance(Duration duration) {
        elapsedNanos.addAndGet(duration.toNanos());
    }

    @Override
    public long read() {
        return elapsedNanos.get();
    }
}
