package uk.gov.hmcts.ccd.config;

import com.github.benmanes.caffeine.cache.AsyncCache;
import org.springframework.cache.caffeine.CaffeineCache;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Caffeine-backed cache where concurrent misses for the same key share one in-flight load.
 *
 * <p>The load runs on the first caller's thread, so request-scoped state such as the security
 * context is available to it. Other callers wait on the same future. If the load fails, every
 * waiting caller receives that failure and the entry is removed, so a later call can retry.
 */
public class SingleFlightCaffeineCache extends CaffeineCache {

    public SingleFlightCaffeineCache(String name, AsyncCache<Object, Object> cache, boolean allowNullValues) {
        super(name, cache, allowNullValues);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T get(Object key, Callable<T> valueLoader) {
        CompletableFuture<Object> load = new CompletableFuture<>();
        CompletableFuture<Object> inFlight = getAsyncCache().asMap().putIfAbsent(key, load);
        if (inFlight == null) {
            inFlight = load;
            try {
                load.complete(toStoreValue(valueLoader.call()));
            } catch (Throwable ex) {
                load.completeExceptionally(ex);
                getAsyncCache().asMap().remove(key, load);
            }
        }
        try {
            return (T) fromStoreValue(inFlight.join());
        } catch (CompletionException ex) {
            throw new ValueRetrievalException(key, valueLoader, ex.getCause());
        }
    }
}
