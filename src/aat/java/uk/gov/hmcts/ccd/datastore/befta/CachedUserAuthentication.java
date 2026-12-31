package uk.gov.hmcts.ccd.datastore.befta;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.Feign;
import feign.FeignException;
import feign.RetryableException;
import feign.Retryer;
import feign.jackson.JacksonDecoder;
import feign.jackson.JacksonEncoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import uk.gov.hmcts.befta.auth.AuthApi;
import uk.gov.hmcts.befta.auth.UserTokenProviderConfig;
import uk.gov.hmcts.befta.data.UserData;
import uk.gov.hmcts.befta.util.EnvironmentVariableUtils;

import java.io.EOFException;
import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;

/** Shares user authentication between scenario steps and teardown without BEFTA's idle-expiry cache. */
final class CachedUserAuthentication {

    private static final Logger LOG = LoggerFactory.getLogger(CachedUserAuthentication.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration TOKEN_LIFETIME = Duration.ofMinutes(10);
    private static final Duration REFRESH_MARGIN = Duration.ofMinutes(1);
    private static final Duration RETRY_BUDGET = Duration.ofSeconds(60);
    private static final int ATTEMPTS = 4;
    private static final Set<Integer> RETRYABLE = Set.of(429, 500, 502, 503, 504);

    private final AuthApi api;
    private final Clock clock;
    private final Sleeper sleeper;
    private final LongSupplier jitterMillis;
    private final Map<Key, Session> sessions = new ConcurrentHashMap<>();

    CachedUserAuthentication() {
        this(Clock.systemUTC(), Thread::sleep, () -> ThreadLocalRandom.current().nextLong(251));
    }

    CachedUserAuthentication(Clock clock, Sleeper sleeper, LongSupplier jitterMillis) {
        this(Feign.builder().encoder(new JacksonEncoder()).decoder(new JacksonDecoder())
            .retryer(Retryer.NEVER_RETRY).target(AuthApi.class,
                EnvironmentVariableUtils.getRequiredVariable("IDAM_API_URL_BASE")),
            clock, sleeper, jitterMillis);
    }

    CachedUserAuthentication(AuthApi api, Clock clock, Sleeper sleeper, LongSupplier jitterMillis) {
        this.api = api;
        this.clock = clock;
        this.sleeper = sleeper;
        this.jitterMillis = jitterMillis;
    }

    void authenticate(UserData user, String clientId) throws ExecutionException {
        Key key = new Key(user.getUsername(), user.getPassword(), clientId);
        Session session = sessions.computeIfAbsent(key, unused -> new Session());
        synchronized (session) {
            if (session.user == null || !clock.instant().isBefore(session.user.refreshAt())) {
                if (clock.instant().isBefore(session.retryAt)) {
                    throw new ExecutionException("IDAM authentication remains rate-limited (HTTP 429); retry after "
                        + session.retryAt, null);
                }
                session.user = refresh(user, clientId, session);
            }
            user.setAccessToken(session.user.token());
            user.setId(session.user.id());
        }
    }

    private AuthenticatedUser refresh(UserData user, String clientId, Session session) throws ExecutionException {
        Instant deadline = clock.instant().plus(RETRY_BUDGET);
        String token = null;
        Instant acquiredAt = null;
        Instant expiresAt = null;
        String stage = "configuration";
        int attempt = 0;
        try {
            UserTokenProviderConfig config = UserTokenProviderConfig.of(clientId);
            for (attempt = 1; attempt <= ATTEMPTS; attempt++) {
                try {
                    if (token == null || !clock.instant().isBefore(expiresAt)) {
                        stage = "token request";
                        acquiredAt = clock.instant();
                        token = requestToken(user, config);
                        if (token == null || token.isBlank()) {
                            throw new IllegalStateException();
                        }
                        expiresAt = tokenExpiry(token, acquiredAt);
                    }
                    if (!clock.instant().isBefore(expiresAt)) {
                        throw new IllegalStateException();
                    }
                    stage = "user lookup";
                    String id = config.isForOidc() ? api.getUserInfo(token).getUid() : api.getUser(token).getId();
                    if (id == null || id.isBlank() || !clock.instant().isBefore(expiresAt)) {
                        throw new IllegalStateException();
                    }
                    Instant maximumExpiry = acquiredAt.plus(TOKEN_LIFETIME);
                    Instant expiry = expiresAt.isBefore(maximumExpiry) ? expiresAt : maximumExpiry;
                    return new AuthenticatedUser(token, id, expiry.minus(REFRESH_MARGIN));
                } catch (FeignException error) {
                    if (!isRetryable(error)) {
                        throw failure(stage, error, attempt);
                    }
                    Instant retryAt = retryAt(error, attempt);
                    if (error.status() == 429) {
                        session.retryAt = retryAt;
                    }
                    if (attempt == ATTEMPTS || !retryAt.isBefore(deadline)) {
                        throw failure(stage, error, attempt);
                    }
                    long delay = Math.max(0, Duration.between(clock.instant(), retryAt).toMillis());
                    LOG.warn("Retrying IDAM {} after HTTP {} (attempt {}/{}), waiting {} ms",
                        stage, error.status(), attempt, ATTEMPTS, delay);
                    sleeper.sleep(delay);
                    if (!clock.instant().isBefore(deadline)) {
                        throw failure(stage, error, attempt);
                    }
                }
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw failure(stage, error, attempt);
        } catch (RuntimeException error) {
            throw failure(stage, error, attempt);
        }
        throw new IllegalStateException("Authentication retry loop exhausted");
    }

    private static boolean isRetryable(FeignException error) {
        if (RETRYABLE.contains(error.status()) || error.status() == -1 && error instanceof RetryableException) {
            return true;
        }
        if (error.status() >= 200 && error.status() < 300) {
            for (Throwable cause = error.getCause(); cause != null; cause = cause.getCause()) {
                if (cause instanceof SocketTimeoutException || cause instanceof SocketException
                    || cause instanceof EOFException) {
                    return true;
                }
            }
        }
        return false;
    }

    private String requestToken(UserData user, UserTokenProviderConfig config) {
        if (config.isForOidc()) {
            return api.generateOIDCToken(config.getClientId(), config.getClientSecret(), "password",
                config.getScopeVariables(), user.getUsername(), user.getPassword()).getAccessToken();
        }
        String basic = "Basic " + Base64.getEncoder().encodeToString(
            (user.getUsername() + ":" + user.getPassword()).getBytes(StandardCharsets.UTF_8));
        String code = api.authenticateUser(basic, "code", config.getClientId(), config.getRedirectUri()).getCode();
        return api.exchangeCode(code, "authorization_code", config.getClientId(), config.getClientSecret(),
            config.getRedirectUri()).getAccessToken();
    }

    private Instant tokenExpiry(String token, Instant acquiredAt) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length == 3) {
                JsonNode expiry = MAPPER.readTree(Base64.getUrlDecoder().decode(parts[1])).path("exp");
                if (expiry.isIntegralNumber() && expiry.canConvertToLong()) {
                    return Instant.ofEpochSecond(expiry.longValue());
                }
            }
        } catch (IOException | IllegalArgumentException | DateTimeException ignored) {
            // Opaque tokens use the agreed ten-minute lifetime assumption.
        }
        return acquiredAt.plus(TOKEN_LIFETIME);
    }

    private Instant retryAt(FeignException error, int attempt) {
        for (Map.Entry<String, Collection<String>> header : error.responseHeaders().entrySet()) {
            if ("Retry-After".equalsIgnoreCase(header.getKey())) {
                for (String value : header.getValue()) {
                    try {
                        String delay = value.trim();
                        if (delay.matches("[0-9]+")) {
                            try {
                                return clock.instant().plusSeconds(Long.parseLong(delay));
                            } catch (DateTimeException | NumberFormatException | ArithmeticException tooLong) {
                                return Instant.MAX;
                            }
                        }
                        Instant retryAt = ZonedDateTime.parse(delay, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                        return retryAt.isBefore(clock.instant()) ? clock.instant() : retryAt;
                    } catch (DateTimeException ignored) {
                        // Invalid headers fall back to bounded exponential backoff.
                    }
                }
            }
        }
        return clock.instant().plusMillis((2000L << (attempt - 1))
            + Math.max(0, Math.min(250, jitterMillis.getAsLong())));
    }

    private ExecutionException failure(String stage, Throwable error, int attempt) {
        String detail = error instanceof FeignException ? "HTTP " + ((FeignException) error).status()
            : error.getClass().getSimpleName();
        String message = "IDAM authentication failed during " + stage + " after " + attempt + " attempt(s) ("
            + detail + ")";
        // Exception bodies can contain credentials/tokens. Preserve diagnostic status without attaching the cause.
        LOG.warn("{}", message);
        return new ExecutionException(message, null);
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private record Key(String username, String password, String clientId) {
        @Override
        public String toString() {
            return "AuthenticationKey[redacted]";
        }
    }

    private static final class Session {
        private AuthenticatedUser user;
        private Instant retryAt = Instant.MIN;
    }

    private record AuthenticatedUser(String token, String id, Instant refreshAt) {
    }
}
