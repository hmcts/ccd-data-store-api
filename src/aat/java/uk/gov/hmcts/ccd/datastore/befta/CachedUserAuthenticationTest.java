package uk.gov.hmcts.ccd.datastore.befta;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import feign.Client;
import feign.Feign;
import feign.FeignException;
import feign.Request;
import feign.Response;
import feign.RetryableException;
import feign.Retryer;
import feign.codec.DecodeException;
import feign.jackson.JacksonDecoder;
import feign.jackson.JacksonEncoder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.mockito.stubbing.OngoingStubbing;
import uk.gov.hmcts.befta.auth.AuthApi;
import uk.gov.hmcts.befta.data.UserData;
import uk.gov.hmcts.befta.util.EnvironmentVariableUtils;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CachedUserAuthenticationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CLIENT = "cached-auth-client";
    private static final String USERNAME = "cleanup@example.test";
    private static final String PASSWORD = "sensitive-password";
    private static final String TOKEN = "sensitive-access-token";
    private static final String USER_ID = "user-id";
    private static final Request REQUEST = Request.create(Request.HttpMethod.POST,
        "http://localhost/o/token", Map.of(), new byte[0], StandardCharsets.UTF_8, null);

    private final AuthApi api = mock(AuthApi.class);
    private final MutableClock clock = new MutableClock();
    private final List<Long> delays = new ArrayList<>();
    private MockedStatic<EnvironmentVariableUtils> environment;
    private CachedUserAuthentication authentication;

    @BeforeEach
    void setUp() {
        environment = fakeEnvironment();
        authentication = new CachedUserAuthentication(api, clock, millis -> {
            delays.add(millis);
            clock.advance(Duration.ofMillis(millis));
        }, () -> 0);
        tokenRequest().thenReturn(token(TOKEN));
        AuthApi.IdamUser user = mock(AuthApi.IdamUser.class);
        when(user.getUid()).thenReturn(USER_ID);
        when(api.getUserInfo(anyString())).thenReturn(user);
    }

    @AfterEach
    void tearDown() {
        environment.close();
    }

    @Test
    void reusesTokenAndIdForFreshScenarioAndCleanupUserObjects() throws Exception {
        UserData scenarioUser = user();
        authentication.authenticate(scenarioUser, CLIENT);
        UserData cleanupUser = user();
        authentication.authenticate(cleanupUser, CLIENT);

        assertEquals(TOKEN, scenarioUser.getAccessToken());
        assertEquals(TOKEN, cleanupUser.getAccessToken());
        assertEquals(USER_ID, cleanupUser.getId());
        verifyTokenRequests(1);
        verify(api).getUserInfo(anyString());
        assertTrue(delays.isEmpty());
    }

    @Test
    void expiresOpaqueTokensNineMinutesAfterAcquisitionDespiteFrequentAccess() throws Exception {
        tokenRequest().thenReturn(token(TOKEN), token("replacement-token"));
        authentication.authenticate(user(), CLIENT);
        for (int minute = 1; minute <= 8; minute++) {
            clock.advance(Duration.ofMinutes(1));
            authentication.authenticate(user(), CLIENT);
        }
        verifyTokenRequests(1);
        clock.advance(Duration.ofMinutes(1));
        UserData refreshed = user();
        authentication.authenticate(refreshed, CLIENT);

        assertEquals("replacement-token", refreshed.getAccessToken());
        verifyTokenRequests(2);
    }

    @Test
    void refreshesJwtOneMinuteBeforeItsEarlierExpiry() throws Exception {
        String jwt = jwt(clock.instant().plusSeconds(180));
        tokenRequest().thenReturn(token(jwt), token(TOKEN));
        authentication.authenticate(user(), CLIENT);
        clock.advance(Duration.ofSeconds(119));
        authentication.authenticate(user(), CLIENT);
        verifyTokenRequests(1);
        clock.advance(Duration.ofSeconds(1));
        UserData refreshed = user();
        authentication.authenticate(refreshed, CLIENT);

        assertEquals(TOKEN, refreshed.getAccessToken());
        verifyTokenRequests(2);
    }

    @Test
    void doesNotExtendTheNineMinuteLimitForALongLivedJwt() throws Exception {
        tokenRequest().thenReturn(token(jwt(clock.instant().plusSeconds(7200))), token(TOKEN));
        authentication.authenticate(user(), CLIENT);
        clock.advance(Duration.ofMinutes(9));
        authentication.authenticate(user(), CLIENT);
        verifyTokenRequests(2);
    }

    @Test
    void neverReusesCredentialsAcrossUsersPasswordsOrClients() throws Exception {
        tokenRequest().thenReturn(token("first"), token("second"), token("third"), token("fourth"));
        List<UserData> users = List.of(user(), new UserData(USERNAME, "different-password"),
            new UserData("other@example.test", PASSWORD), user());
        for (int index = 0; index < users.size(); index++) {
            authentication.authenticate(users.get(index), index == 3 ? "other-client" : CLIENT);
        }
        assertEquals(List.of("first", "second", "third", "fourth"),
            users.stream().map(UserData::getAccessToken).toList());
        verifyTokenRequests(4);
    }

    @Test
    void coalescesConcurrentLoginsForTheSameCredentials() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(6)) {
            List<java.util.concurrent.Future<UserData>> results = new ArrayList<>();
            for (int worker = 0; worker < 6; worker++) {
                results.add(workers.submit(() -> {
                    try (MockedStatic<EnvironmentVariableUtils> ignored = fakeEnvironment()) {
                        assertTrue(start.await(5, TimeUnit.SECONDS));
                        UserData result = user();
                        authentication.authenticate(result, CLIENT);
                        return result;
                    }
                }));
            }
            start.countDown();
            for (var result : results) {
                assertEquals(TOKEN, result.get(10, TimeUnit.SECONDS).getAccessToken());
            }
        }
        verifyTokenRequests(1);
        verify(api).getUserInfo(anyString());
    }

    @Test
    void rejectsAnAlreadyExpiredJwtWithoutCachingIt() throws Exception {
        tokenRequest().thenReturn(token(jwt(clock.instant().minusSeconds(1))), token(TOKEN));
        assertThrows(ExecutionException.class, () -> authentication.authenticate(user(), CLIENT));
        UserData recovered = user();
        authentication.authenticate(recovered, CLIENT);

        assertEquals(TOKEN, recovered.getAccessToken());
        verifyTokenRequests(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 502, 503, 504})
    void recoversFromTransientTokenFailures(int status) throws Exception {
        tokenRequest().thenThrow(httpFailure(status, Map.of())).thenReturn(token(TOKEN));
        authentication.authenticate(user(), CLIENT);
        assertEquals(List.of(2000L), delays);
        verifyTokenRequests(2);
    }

    @Test
    void recoversFromANetworkFailure() throws Exception {
        tokenRequest().thenThrow(new RetryableException(-1, PASSWORD, Request.HttpMethod.POST,
            new IOException(TOKEN), (Long) null, REQUEST)).thenReturn(token(TOKEN));
        authentication.authenticate(user(), CLIENT);
        assertEquals(List.of(2000L), delays);
        verifyTokenRequests(2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void retriesFeignResponseBodyTimeoutsWithoutRepeatingSuccessfulTokenRequests(boolean failTokenRequest)
        throws Exception {
        AtomicInteger tokenRequests = new AtomicInteger();
        AtomicInteger userLookups = new AtomicInteger();
        useHttpClient((request, options) -> {
            boolean tokenRequest = request.url().endsWith("/o/token");
            int call = tokenRequest ? tokenRequests.incrementAndGet() : userLookups.incrementAndGet();
            Response.Builder response = Response.builder().status(200).reason("OK").request(request)
                .headers(Map.of("Content-Type", List.of("application/json")));
            if (tokenRequest == failTokenRequest && call == 1) {
                return response.body(new InputStream() {
                    @Override
                    public int read() throws IOException {
                        throw new SocketTimeoutException(TOKEN);
                    }
                }, null).build();
            }
            return response.body(MAPPER.writeValueAsString(tokenRequest
                ? Map.of("access_token", TOKEN) : Map.of("uid", USER_ID)), StandardCharsets.UTF_8).build();
        });

        UserData authenticated = user();
        authentication.authenticate(authenticated, CLIENT);

        assertEquals(TOKEN, authenticated.getAccessToken());
        assertEquals(USER_ID, authenticated.getId());
        assertEquals(failTokenRequest ? 2 : 1, tokenRequests.get());
        assertEquals(failTokenRequest ? 1 : 2, userLookups.get());
        assertEquals(List.of(2000L), delays);
    }

    @ParameterizedTest
    @MethodSource("responseReadFailures")
    void retriesTransportCausesOnSuccessfulResponses(IOException cause) throws Exception {
        tokenRequest().thenThrow(new DecodeException(200, PASSWORD, REQUEST, cause)).thenReturn(token(TOKEN));

        authentication.authenticate(user(), CLIENT);

        assertEquals(List.of(2000L), delays);
        verifyTokenRequests(2);
    }

    @Test
    void doesNotRetryPermanentStatusEvenWithATransportCause() {
        tokenRequest().thenThrow(new DecodeException(401, PASSWORD, REQUEST, new SocketTimeoutException(TOKEN)));

        ExecutionException failure = assertThrows(ExecutionException.class,
            () -> authentication.authenticate(user(), CLIENT));

        assertTrue(delays.isEmpty());
        verifyTokenRequests(1);
        assertRedacted(failure);
    }

    @Test
    void doesNotRetryMalformedSuccessfulResponseJson() {
        AtomicInteger calls = new AtomicInteger();
        useHttpClient((request, options) -> {
            calls.incrementAndGet();
            return Response.builder().status(200).reason("OK").request(request).headers(Map.of())
                .body("{\"access_token\":", StandardCharsets.UTF_8).build();
        });

        ExecutionException failure = assertThrows(ExecutionException.class,
            () -> authentication.authenticate(user(), CLIENT));

        assertTrue(delays.isEmpty());
        assertEquals(1, calls.get());
        assertRedacted(failure);
    }

    @Test
    void retriesUserInfoWithoutRequestingAnotherToken() throws Exception {
        AuthApi.IdamUser user = mock(AuthApi.IdamUser.class);
        when(user.getUid()).thenReturn(USER_ID);
        when(api.getUserInfo(anyString())).thenThrow(httpFailure(503, Map.of())).thenReturn(user);
        UserData authenticated = user();
        authentication.authenticate(authenticated, CLIENT);

        assertEquals(USER_ID, authenticated.getId());
        assertEquals(List.of(2000L), delays);
        verifyTokenRequests(1);
        verify(api, times(2)).getUserInfo(anyString());
    }

    @Test
    void stopsAfterFourAttemptsWithExponentialBackoffAndRedactedFailure() {
        tokenRequest().thenThrow(httpFailure(429, Map.of()));
        ExecutionException failure = assertThrows(ExecutionException.class,
            () -> authentication.authenticate(user(), CLIENT));

        assertEquals(List.of(2000L, 4000L, 8000L), delays);
        verifyTokenRequests(4);
        assertRedacted(failure);
    }

    @Test
    void cleanupFailsFastDuringTheCooldownAfterExhaustedThrottlingRetries() throws Exception {
        FeignException throttled = httpFailure(429, Map.of());
        tokenRequest().thenThrow(throttled, throttled, throttled, throttled).thenReturn(token(TOKEN));
        assertThrows(ExecutionException.class, () -> authentication.authenticate(user(), CLIENT));
        assertEquals(List.of(2000L, 4000L, 8000L), delays);

        ExecutionException cooldown = assertThrows(ExecutionException.class,
            () -> authentication.authenticate(user(), CLIENT));
        assertRedacted(cooldown);
        verifyTokenRequests(4);

        clock.advance(Duration.ofSeconds(16));
        UserData recovered = user();
        authentication.authenticate(recovered, CLIENT);
        assertEquals(TOKEN, recovered.getAccessToken());
        assertEquals(USER_ID, recovered.getId());
        verifyTokenRequests(5);
    }

    @Test
    void sharesTheFullServerCooldownWhenRetryAfterExceedsTheAttemptBudget() throws Exception {
        tokenRequest().thenThrow(httpFailure(429, Map.of("Retry-After", List.of("120"))))
            .thenReturn(token(TOKEN));
        assertThrows(ExecutionException.class, () -> authentication.authenticate(user(), CLIENT));

        ExecutionException cooldown = assertThrows(ExecutionException.class,
            () -> authentication.authenticate(user(), CLIENT));
        assertRedacted(cooldown);
        clock.advance(Duration.ofSeconds(119));
        assertThrows(ExecutionException.class, () -> authentication.authenticate(user(), CLIENT));
        verifyTokenRequests(1);
        assertTrue(delays.isEmpty());

        clock.advance(Duration.ofSeconds(1));
        UserData recovered = user();
        authentication.authenticate(recovered, CLIENT);
        assertEquals(TOKEN, recovered.getAccessToken());
        verifyTokenRequests(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404})
    void doesNotRetryPermanentAuthenticationErrors(int status) {
        tokenRequest().thenThrow(httpFailure(status, Map.of()));
        ExecutionException failure = assertThrows(ExecutionException.class,
            () -> authentication.authenticate(user(), CLIENT));
        assertTrue(delays.isEmpty());
        verifyTokenRequests(1);
        assertRedacted(failure);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Retry-After", "retry-after", "rEtRy-AfTeR"})
    void honoursRetryAfterSecondsRegardlessOfHeaderCase(String header) throws Exception {
        tokenRequest().thenThrow(httpFailure(429, Map.of(header, List.of("7")))).thenReturn(token(TOKEN));
        authentication.authenticate(user(), CLIENT);
        assertEquals(List.of(7000L), delays);
    }

    @Test
    void honoursRetryAfterHttpDates() throws Exception {
        String date = DateTimeFormatter.RFC_1123_DATE_TIME.format(clock.instant().plusSeconds(11)
            .atZone(ZoneOffset.UTC));
        tokenRequest().thenThrow(httpFailure(429, Map.of("Retry-After", List.of(date)))).thenReturn(token(TOKEN));
        authentication.authenticate(user(), CLIENT);
        assertEquals(List.of(11000L), delays);
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid", "-1"})
    void fallsBackToBackoffForMalformedRetryAfter(String value) throws Exception {
        tokenRequest().thenThrow(httpFailure(429, Map.of("Retry-After", List.of(value)))).thenReturn(token(TOKEN));
        authentication.authenticate(user(), CLIENT);
        assertEquals(List.of(2000L), delays);
    }

    @ParameterizedTest
    @ValueSource(strings = {"60", "120", "9223372036854775807", "999999999999999999999999999999999"})
    void doesNotRetryEarlyWhenRetryAfterExceedsTheTimeBudget(String delay) {
        tokenRequest().thenThrow(httpFailure(429, Map.of("Retry-After", List.of(delay))));
        assertThrows(ExecutionException.class, () -> authentication.authenticate(user(), CLIENT));
        assertThrows(ExecutionException.class, () -> authentication.authenticate(user(), CLIENT));
        verifyTokenRequests(1);
        assertTrue(delays.isEmpty());
    }

    @Test
    void countsTimeSpentInRequestsAgainstTheRetryBudget() {
        tokenRequest().thenAnswer(call -> {
            clock.advance(Duration.ofSeconds(59));
            throw httpFailure(503, Map.of());
        });
        assertThrows(ExecutionException.class, () -> authentication.authenticate(user(), CLIENT));
        verifyTokenRequests(1);
        assertTrue(delays.isEmpty());
    }

    @Test
    void doesNotStartAnotherRequestIfTheRetrySleepOverrunsItsBudget() {
        authentication = new CachedUserAuthentication(api, clock,
            millis -> clock.advance(Duration.ofSeconds(61)), () -> 0);
        tokenRequest().thenThrow(httpFailure(503, Map.of()));
        assertThrows(ExecutionException.class, () -> authentication.authenticate(user(), CLIENT));
        verifyTokenRequests(1);
    }

    @Test
    void restoresTheInterruptFlagWhenRetrySleepIsInterrupted() {
        authentication = new CachedUserAuthentication(api, clock, millis -> {
            throw new InterruptedException(PASSWORD);
        }, () -> 0);
        tokenRequest().thenThrow(httpFailure(429, Map.of()));
        try {
            ExecutionException failure = assertThrows(ExecutionException.class,
                () -> authentication.authenticate(user(), CLIENT));
            assertTrue(Thread.currentThread().isInterrupted());
            verifyTokenRequests(1);
            assertRedacted(failure);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void preservesTheLegacyOauthFlow() throws Exception {
        environment.when(() -> EnvironmentVariableUtils.getOptionalVariable(anyString())).thenReturn("OAUTH2");
        AuthApi.AuthenticateUserResponse code = mock(AuthApi.AuthenticateUserResponse.class);
        when(code.getCode()).thenReturn("authorization-code");
        when(api.authenticateUser(anyString(), anyString(), anyString(), anyString())).thenReturn(code);
        when(api.exchangeCode(anyString(), anyString(), anyString(), anyString(), anyString()))
            .thenReturn(token(TOKEN));
        AuthApi.User legacyUser = mock(AuthApi.User.class);
        when(legacyUser.getId()).thenReturn(USER_ID);
        when(api.getUser(anyString())).thenReturn(legacyUser);
        UserData user = user();
        authentication.authenticate(user, CLIENT);

        assertEquals(TOKEN, user.getAccessToken());
        assertEquals(USER_ID, user.getId());
        verifyTokenRequests(0);
        verify(api, never()).getUserInfo(anyString());
    }

    @Test
    void defaultHttpClientDoesNotMultiplyTheFourAttemptRetryLimit() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            exchange.getRequestBody().close();
            exchange.getResponseHeaders().add("Retry-After", "0");
            exchange.sendResponseHeaders(429, -1);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort();
            environment.when(() -> EnvironmentVariableUtils.getRequiredVariable("IDAM_API_URL_BASE"))
                .thenReturn(endpoint);
            CachedUserAuthentication realAuthentication = new CachedUserAuthentication(clock, millis -> {
                delays.add(millis);
                clock.advance(Duration.ofMillis(millis));
            }, () -> 0);
            assertThrows(ExecutionException.class, () -> realAuthentication.authenticate(user(), CLIENT));
            assertEquals(4, calls.get());
            assertEquals(List.of(2000L, 4000L, 8000L), delays);
        } finally {
            server.stop(0);
        }
    }

    private void useHttpClient(Client client) {
        AuthApi httpApi = Feign.builder().encoder(new JacksonEncoder()).decoder(new JacksonDecoder())
            .retryer(Retryer.NEVER_RETRY).client(client).target(AuthApi.class, "http://unused.test");
        authentication = new CachedUserAuthentication(httpApi, clock, millis -> {
            delays.add(millis);
            clock.advance(Duration.ofMillis(millis));
        }, () -> 0);
    }

    private static Stream<IOException> responseReadFailures() {
        return Stream.of(new SocketTimeoutException(TOKEN), new SocketException(TOKEN), new EOFException(TOKEN),
            new IOException(PASSWORD, new SocketTimeoutException(TOKEN)));
    }

    private OngoingStubbing<AuthApi.TokenExchangeResponse> tokenRequest() {
        return when(api.generateOIDCToken(
            anyString(), anyString(), anyString(), anyString(), anyString(), anyString()));
    }

    private void verifyTokenRequests(int count) {
        verify(api, times(count)).generateOIDCToken(
            anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    private static UserData user() {
        return new UserData(USERNAME, PASSWORD);
    }

    private static AuthApi.TokenExchangeResponse token(String value) {
        return MAPPER.convertValue(Map.of("access_token", value), AuthApi.TokenExchangeResponse.class);
    }

    private static String jwt(Instant expiry) {
        String payload = "{\"exp\":" + expiry.getEpochSecond() + "}";
        return "eyJhbGciOiJub25lIn0." + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + ".signature";
    }

    private static FeignException httpFailure(int status, Map<String, Collection<String>> headers) {
        return FeignException.errorStatus("AuthApi#authenticate", Response.builder().status(status)
            .reason("Authentication failed").request(REQUEST).headers(headers)
            .body(PASSWORD + " " + TOKEN, StandardCharsets.UTF_8).build());
    }

    private static void assertRedacted(Throwable failure) {
        StringWriter text = new StringWriter();
        failure.printStackTrace(new PrintWriter(text));
        assertFalse(text.toString().contains(PASSWORD));
        assertFalse(text.toString().contains(TOKEN));
    }

    private static MockedStatic<EnvironmentVariableUtils> fakeEnvironment() {
        MockedStatic<EnvironmentVariableUtils> mock = mockStatic(EnvironmentVariableUtils.class);
        mock.when(() -> EnvironmentVariableUtils.getRequiredVariable(anyString(), anyString()))
            .thenReturn("default-client");
        mock.when(() -> EnvironmentVariableUtils.getRequiredVariable(anyString())).thenReturn("client-setting");
        mock.when(() -> EnvironmentVariableUtils.getOptionalVariable(anyString())).thenReturn("OIDC");
        mock.when(() -> EnvironmentVariableUtils.getConditionallyRequiredVariable(
            anyString(), anyString(), anyString()))
            .thenReturn("profile openid roles");
        return mock;
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-02T10:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
