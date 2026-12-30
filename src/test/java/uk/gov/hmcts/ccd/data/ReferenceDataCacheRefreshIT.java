package uk.gov.hmcts.ccd.data;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import com.github.tomakehurst.wiremock.matching.RequestPattern;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.verification.VerificationResult;
import org.awaitility.Durations;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import uk.gov.hmcts.ccd.domain.model.refdata.BuildingLocation;
import uk.gov.hmcts.ccd.domain.model.refdata.ServiceReferenceData;

import java.util.List;
import java.util.function.Predicate;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static uk.gov.hmcts.ccd.data.ReferenceDataRepository.BUILDING_LOCATIONS_PATH;
import static uk.gov.hmcts.ccd.data.ReferenceDataRepository.SERVICES_PATH;

@Isolated("Isolate from other integration tests that may utilise the same ReferenceData cache.")
@TestPropertySource(locations = "classpath:cache-refresh-schedule.properties")
class ReferenceDataCacheRefreshIT extends AbstractReferenceDataIT {

    private final List<BuildingLocation> updatedBuildingLocations = ReferenceDataTestFixtures.buildingLocations("2");
    private final List<ServiceReferenceData> updatedServices = ReferenceDataTestFixtures.services(22);

    @Test
    void testShouldRefreshBuildingLocationCacheOnScheduleSuccessfully() {
        // GIVEN
        cacheContainsInitialReferenceData();
        updateUpstreamReferenceData();

        // WHEN/THEN
        await()
            .atMost(Durations.FIVE_SECONDS)
            .untilAsserted(() -> assertThat(underTest.getBuildingLocations())
                .isNotEmpty()
                .hasSameElementsAs(updatedBuildingLocations));

        verifyWiremockInvocation(BUILDING_LOCATIONS_PATH, 2);
    }

    @Test
    void testShouldRefreshServicesCacheOnScheduleSuccessfully() {
        // GIVEN
        cacheContainsInitialReferenceData();
        updateUpstreamReferenceData();

        // WHEN/THEN
        await()
            .atMost(Durations.FIVE_SECONDS)
            .untilAsserted(() -> assertThat(underTest.getServices())
                .isNotEmpty()
                .hasSameElementsAs(updatedServices));

        verifyWiremockInvocation(SERVICES_PATH, 2);
    }

    @Test
    void testShouldNotRefreshBuildingLocationsCacheWhenBuildingLocationsCannotBeRetrieved() {
        // GIVEN
        cacheContainsInitialReferenceData();
        referenceDataNotFoundUpstream();

        // WHEN/THEN
        await()
            .atMost(Durations.FIVE_SECONDS)
            .untilAsserted(() -> {
                assertRefreshResponse(BUILDING_LOCATIONS_PATH,
                    response -> response.getStatus() == HttpStatus.NOT_FOUND.value());
                assertThat(underTest.getBuildingLocations())
                    .isNotEmpty()
                    .hasSameElementsAs(initialBuildingLocations);
            });
    }

    @Test
    void testShouldNotRefreshServicesCacheWhenServicesCannotBeRetrieved() {
        // GIVEN
        cacheContainsInitialReferenceData();
        referenceDataNotFoundUpstream();

        // WHEN/THEN
        await()
            .atMost(Durations.FIVE_SECONDS)
            .untilAsserted(() -> {
                assertRefreshResponse(SERVICES_PATH,
                    response -> response.getStatus() == HttpStatus.NOT_FOUND.value());
                assertThat(underTest.getServices())
                    .isNotEmpty()
                    .hasSameElementsAs(initialServices);
            });
    }

    @Test
    void testThatExceptionShouldNotDisableCacheRefreshScheduler() {
        // GIVEN/WHEN
        await().atMost(Durations.TEN_SECONDS).untilAsserted(this::cacheContainsInitialReferenceData);
        stubUpstreamFault(BUILDING_LOCATIONS_PATH, BUILDING_LOCATIONS_STUB_ID);

        await()
            .atMost(Durations.TEN_SECONDS)
            .untilAsserted(() -> {
                assertRefreshResponse(BUILDING_LOCATIONS_PATH,
                    response -> response.getFault() == Fault.MALFORMED_RESPONSE_CHUNK);
                assertThat(underTest.getBuildingLocations())
                    .isNotEmpty()
                    .hasSameElementsAs(initialBuildingLocations);
            });

        updateUpstreamReferenceData();

        // THEN
        await()
            .atMost(Durations.FIVE_SECONDS)
            .untilAsserted(() -> assertThat(underTest.getBuildingLocations())
                .isNotEmpty()
                .hasSameElementsAs(updatedBuildingLocations));

        verifyWiremockInvocation(BUILDING_LOCATIONS_PATH, 3);
    }

    private void updateUpstreamReferenceData() {
        editSuccessStub(BUILDING_LOCATIONS_PATH,
            objectToJsonString(updatedBuildingLocations),
            BUILDING_LOCATIONS_STUB_ID);
        editSuccessStub(SERVICES_PATH, objectToJsonString(updatedServices), SERVICES_STUB_ID);
    }

    private void referenceDataNotFoundUpstream() {
        stubNotFound(BUILDING_LOCATIONS_PATH, BUILDING_LOCATIONS_STUB_ID);
        stubNotFound(SERVICES_PATH, SERVICES_STUB_ID);
    }

    private void assertRefreshResponse(String path, Predicate<ResponseDefinition> expectedResponse) {
        assertThat(wireMockServer.getAllServeEvents().stream()
            .filter(ServeEvent::getWasMatched)
            .filter(event -> event.getRequest().getUrl().equals(path))
            .map(ServeEvent::getResponseDefinition)
            .anyMatch(expectedResponse))
            .as("Expected a scheduled refresh to receive the configured response from %s", path)
            .isTrue();
    }

    private void verifyWiremockInvocation(final String path, final int count) {
        final RequestPattern requestPattern = getRequestedFor(urlPathEqualTo(path)).build();

        await()
            .atMost(Durations.FIVE_SECONDS)
            .untilAsserted(() -> {
                final VerificationResult verificationResult = wireMockServer.countRequestsMatching(requestPattern);

                assertThat(verificationResult)
                    .isNotNull();

                assertThat(verificationResult.getCount())
                    .as("Expected WireMock path %s to be called at least %s times", path, count)
                    .isGreaterThanOrEqualTo(count);
            });
    }

    private void cacheContainsInitialReferenceData() {
        stubSuccess(BUILDING_LOCATIONS_PATH, objectToJsonString(initialBuildingLocations), BUILDING_LOCATIONS_STUB_ID);
        stubSuccess(SERVICES_PATH, objectToJsonString(initialServices), SERVICES_STUB_ID);

        final List<BuildingLocation> cachedBuildingLocations = underTest.getBuildingLocations();
        final List<ServiceReferenceData> cachedServices = underTest.getServices();

        assertThat(cachedBuildingLocations)
            .isNotEmpty();
        assertThat(cachedServices)
            .isNotEmpty();
    }
}
