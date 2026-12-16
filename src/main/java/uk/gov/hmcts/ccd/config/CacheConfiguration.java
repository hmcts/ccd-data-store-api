package uk.gov.hmcts.ccd.config;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurerSupport;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import uk.gov.hmcts.ccd.ApplicationParams;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static uk.gov.hmcts.ccd.data.ReferenceDataRepository.BUILDING_LOCATIONS_CACHE;
import static uk.gov.hmcts.ccd.data.ReferenceDataRepository.SERVICES_CACHE;

@Configuration
@EnableCaching
@EnableScheduling
@Slf4j
public class CacheConfiguration extends CachingConfigurerSupport {

    private static final int TTL_ZERO = 0;

    // Definition caches populated via @Cacheable(sync = true): concurrent misses share one load.
    private static final Set<String> SINGLE_FLIGHT_CACHES = Set.of(
        "caseTypeDefinitionsCache",
        "userRolesCache",
        "caseTypeDefinitionLatestVersionCache",
        "jurisdictionCache",
        "allJurisdictionsCache",
        "workBasketResultCache",
        "searchResultCache",
        "searchCasesResultCache",
        "searchInputDefinitionCache",
        "workbasketInputDefinitionCache",
        "caseTabCollectionCache",
        "wizardPageCollectionCache",
        "bannersCache",
        "jurisdictionUiConfigsCache"
    );

    private final ApplicationParams applicationParams;

    // create a Caffeine Cache manager
    private final CaffeineCacheManager caffeineCacheManager = new CaffeineCacheManager() {
        @Override
        protected Cache adaptCaffeineCache(String name, AsyncCache<Object, Object> cache) {
            return new SingleFlightCaffeineCache(name, cache, isAllowNullValues());
        }
    };

    public CacheConfiguration(ApplicationParams applicationParams) {
        this.applicationParams = applicationParams;
    }

    @Bean
    public CacheManager cacheManager() {
        final int defaultMaxIdle = applicationParams.getDefaultCacheMaxIdleSecs();
        final int defaultCacheTtl = applicationParams.getDefaultCacheTtlSecs();
        final int userCacheTtl = applicationParams.getUserCacheTTLSecs();
        final int userRoleCacheTtl = applicationParams.getUserRoleCacheTTLSecs();
        final int jurisdictionCacheTtl = applicationParams.getJurisdictionTTLSecs();
        final int systemUserTokenCacheTTLSecs = applicationParams.getSystemUserTokenCacheTTLSecs();

        log.info("""
                Cache Configuration Parameters:
                defaultMaxIdle (Default Cache Max Idle): {},
                defaultCacheTtl (Default Cache TTL): {},
                userCacheTtl (User Cache TTL): {},
                userRoleCacheTtl (User Role Cache TTL): {},
                jurisdictionCacheTtl (Jurisdiction Cache TTL): {},
                systemUserTokenCacheTTLSecs (System User Token Cache TTL): {}""",
            defaultMaxIdle, defaultCacheTtl, userCacheTtl, userRoleCacheTtl, jurisdictionCacheTtl,
            systemUserTokenCacheTTLSecs);

        var cacheManager = new SimpleCacheManager();
        cacheManager.setCaches(List.of(
            newMapConfigWithMaxIdle("caseTypeDefinitionsCache", defaultMaxIdle),
            newMapConfigWithMaxIdle("workBasketResultCache", defaultMaxIdle),
            newMapConfigWithMaxIdle("searchResultCache", defaultMaxIdle),
            newMapConfigWithMaxIdle("searchCasesResultCache", defaultMaxIdle),
            newMapConfigWithMaxIdle("searchInputDefinitionCache", defaultMaxIdle),
            newMapConfigWithMaxIdle("workbasketInputDefinitionCache", defaultMaxIdle),
            newMapConfigWithMaxIdle("caseTabCollectionCache", defaultMaxIdle),
            newMapConfigWithMaxIdle("wizardPageCollectionCache", defaultMaxIdle),
            newMapConfigWithMaxIdle("caseTypePseudoRoleToAccessProfileCache", defaultMaxIdle),

            newMapConfigWithTtl("allJurisdictionsCache", jurisdictionCacheTtl),
            newMapConfigWithTtl("userRolesCache", userRoleCacheTtl),
            newMapConfigWithTtl("userInfoCache", userCacheTtl),
            newMapConfigWithTtl("idamUserRoleCache", userCacheTtl),
            newMapConfigWithTtl("systemUserTokenCache", systemUserTokenCacheTTLSecs),
            newMapConfigWithTtl("bannersCache", defaultCacheTtl),
            newMapConfigWithTtl("jurisdictionUiConfigsCache", defaultCacheTtl),
            newMapConfigWithTtl("caseTypeDefinitionLatestVersionCache", defaultCacheTtl),
            newMapConfigWithTtl("caseRolesCache", defaultCacheTtl),
            newMapConfigWithTtl("jurisdictionCache", jurisdictionCacheTtl),
            newMapConfigWithTtl("idamUserByIdCache", userCacheTtl),
            newMapConfigWithTtl(BUILDING_LOCATIONS_CACHE, applicationParams.getRefDataCacheTtlInSec()),
            newMapConfigWithTtl(SERVICES_CACHE, applicationParams.getRefDataCacheTtlInSec())
        ));

        caffeineCacheManager.setCaffeine(Caffeine.newBuilder().recordStats());
        caffeineCacheManager.setCacheNames(cacheManager.getCacheNames());
        return caffeineCacheManager;
    }

    private CaffeineCache newMapConfigWithMaxIdle(final String cacheName, final Integer maxIdle) {
        return buildCache(cacheName, TTL_ZERO, maxIdle);
    }

    private CaffeineCache newMapConfigWithTtl(final String cacheName, final Integer ttl) {
        return buildCache(cacheName, ttl, applicationParams.getDefaultCacheMaxIdleSecs());
    }

    private CaffeineCache buildCache(String cacheName, int ttl, int maxIdle) {
        Caffeine<Object, Object> cacheBuilder = Caffeine.newBuilder();
        if (ttl > TTL_ZERO) {
            cacheBuilder.expireAfterWrite(Duration.ofSeconds(ttl));
        }

        if (maxIdle > TTL_ZERO) {
            cacheBuilder.expireAfterAccess(Duration.ofSeconds(maxIdle));
        }

        cacheBuilder.maximumSize(applicationParams.getDefaultCacheMaxSize());
        log.debug("creating custom cache: name='{}'", cacheName);
        CaffeineCache caffeineCache = new CaffeineCache(cacheName, cacheBuilder.recordStats().build());
        if (SINGLE_FLIGHT_CACHES.contains(cacheName)) {
            caffeineCacheManager.registerCustomCache(cacheName, cacheBuilder.buildAsync());
        } else {
            caffeineCacheManager.registerCustomCache(cacheName, cacheBuilder.build());
        }
        log.debug("registering custom cache: name='{}'", cacheName);

        return caffeineCache;

    }
}
