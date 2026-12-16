package uk.gov.hmcts.ccd.data.definition;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import uk.gov.hmcts.ccd.WireMockBaseTest;
import uk.gov.hmcts.ccd.domain.model.definition.CaseTypeDefinition;
import uk.gov.hmcts.ccd.domain.model.definition.UserRole;
import uk.gov.hmcts.ccd.endpoint.exceptions.ServiceException;

import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static uk.gov.hmcts.ccd.ApplicationParams.encodeBase64;

class DefinitionCacheConcurrencyIT extends WireMockBaseTest {

    private static final int CONCURRENT_CALLERS = 10;
    private static final int DEFINITION_STORE_DELAY_MS = 500;
    private static final int RETRY_MAX_ATTEMPTS = 5; // definition-store.retry.maxAttempts in test.properties

    @Inject
    @Qualifier(DefaultCaseDefinitionRepository.QUALIFIER)
    private CaseDefinitionRepository caseDefinitionRepository;

    @Test
    void concurrentMissesForSameUserRoleLoadFromDefinitionStoreOnce() throws Exception {
        String role = "caseworker-concurrency-test";
        String encodedRole = encodeBase64(role);
        stubFor(get(urlPathEqualTo("/api/user-role"))
            .withQueryParam("role", equalTo(encodedRole))
            .willReturn(okJson("{\"role\":\"" + role + "\",\"security_classification\":\"PUBLIC\"}")
                .withFixedDelay(DEFINITION_STORE_DELAY_MS)));

        List<UserRole> results = callConcurrently(() -> caseDefinitionRepository.getUserRoleClassifications(role));

        results.forEach(result -> assertEquals(role, result.getRole()));
        wireMockServer.verify(1, getRequestedFor(urlPathEqualTo("/api/user-role"))
            .withQueryParam("role", equalTo(encodedRole)));
    }

    @Test
    void concurrentMissesForSameCaseTypeLoadFromDefinitionStoreOnce() throws Exception {
        String caseTypeId = "ConcurrencyTestCaseType";
        String path = "/api/data/case-type/" + caseTypeId;
        stubFor(get(urlPathEqualTo(path))
            .willReturn(okJson("{\"id\":\"" + caseTypeId + "\",\"case_fields\":[]}")
                .withFixedDelay(DEFINITION_STORE_DELAY_MS)));

        List<CaseTypeDefinition> results = callConcurrently(() -> caseDefinitionRepository.getCaseType(1, caseTypeId));

        results.forEach(result -> assertEquals(caseTypeId, result.getId()));
        wireMockServer.verify(1, getRequestedFor(urlPathEqualTo(path)));
    }

    @Test
    void concurrentMissesShareOneFailedLoadAndALaterCallRetries() throws Exception {
        String caseTypeId = "FailingConcurrencyTestCaseType";
        String path = "/api/data/case-type/" + caseTypeId;
        stubFor(get(urlPathEqualTo(path))
            .willReturn(serverError().withFixedDelay(DEFINITION_STORE_DELAY_MS)));

        List<Throwable> failures = callConcurrentlyExpectingFailure(
            () -> caseDefinitionRepository.getCaseType(1, caseTypeId));

        failures.forEach(failure -> assertInstanceOf(ServiceException.class, failure));
        wireMockServer.verify(RETRY_MAX_ATTEMPTS, getRequestedFor(urlPathEqualTo(path)));

        assertThrows(ServiceException.class, () -> caseDefinitionRepository.getCaseType(1, caseTypeId));
        wireMockServer.verify(2 * RETRY_MAX_ATTEMPTS, getRequestedFor(urlPathEqualTo(path)));
    }

    private <T> List<Throwable> callConcurrentlyExpectingFailure(Callable<T> call) throws Exception {
        List<Throwable> failures = new ArrayList<>();
        for (Future<T> future : submitConcurrently(call)) {
            failures.add(assertThrows(ExecutionException.class, () -> future.get(30, TimeUnit.SECONDS)).getCause());
        }
        return failures;
    }

    private <T> List<T> callConcurrently(Callable<T> call) throws Exception {
        List<T> results = new ArrayList<>();
        for (Future<T> future : submitConcurrently(call)) {
            results.add(future.get(10, TimeUnit.SECONDS));
        }
        return results;
    }

    private <T> List<Future<T>> submitConcurrently(Callable<T> call) {
        ExecutorService executor = Executors.newFixedThreadPool(CONCURRENT_CALLERS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = IntStream.range(0, CONCURRENT_CALLERS)
            .mapToObj(i -> executor.submit(() -> {
                start.await();
                return call.call();
            }))
            .toList();
        start.countDown();
        executor.shutdown();
        return futures;
    }
}
