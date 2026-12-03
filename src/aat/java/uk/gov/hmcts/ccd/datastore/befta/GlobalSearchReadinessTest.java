package uk.gov.hmcts.ccd.datastore.befta;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import uk.gov.hmcts.befta.data.HttpTestData;
import uk.gov.hmcts.befta.data.HttpTestDataSource;
import uk.gov.hmcts.befta.data.ResponseData;
import uk.gov.hmcts.befta.exception.FunctionalTestException;
import uk.gov.hmcts.befta.factory.HttpTestDataSourceFactory;
import uk.gov.hmcts.befta.player.BackEndFunctionalTestScenarioContext;
import uk.gov.hmcts.befta.util.DynamicValueInjector;
import uk.gov.hmcts.befta.util.MapVerifier;
import uk.gov.hmcts.befta.util.Retryable;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GlobalSearchReadinessTest {

    private static final String CASE_REFERENCE = "1234567890123456";
    private static final HttpTestDataSource DATA_SOURCE =
        HttpTestDataSourceFactory.createHttpTestDataSource(new String[]{"features"});

    private final DataStoreTestAutomationAdapter adapter = new DataStoreTestAutomationAdapter();

    @ParameterizedTest
    @CsvSource({
        "F-1005_WaitForCreatedCase,F-1005_CreateCasePreRequisiteCaseworker,FT_GlobalSearch",
        "F-1005_WaitForUpdatedCase,F-1005_CreateCasePreRequisiteCaseworker,FT_GlobalSearch",
        "F-1005_WaitForSecondCase,F-1005_CreateSecondCasePreRequisiteCaseworker,FT_GlobalSearch",
        "F-1005_WaitForMasterCase,F-1005_CreateCaseMasterCaseType,FT_MasterCaseType",
        "F-1005_WaitForCallbackCase,F-1005_CreateCaseWithCallback,FT_GlobalSearch"
    })
    void configuresPollingOnlyForReadinessProbe(String fixtureId, String creationId, String caseType) {
        HttpTestData data = DATA_SOURCE.getDataForTestCall(fixtureId);
        BackEndFunctionalTestScenarioContext root = mock(BackEndFunctionalTestScenarioContext.class);
        BackEndFunctionalTestScenarioContext creation = mock(BackEndFunctionalTestScenarioContext.class);
        HttpTestData creationData = mock(HttpTestData.class);
        ResponseData creationResponse = mock(ResponseData.class);
        when(root.getChildContexts()).thenReturn(Map.of(creationId, creation));
        when(creation.getTestData()).thenReturn(creationData);
        when(creationData.getActualResponse()).thenReturn(creationResponse);
        when(creationResponse.getBody()).thenReturn(Map.of("id", Long.parseLong(CASE_REFERENCE)));
        BackEndFunctionalTestScenarioContext probe = mock(BackEndFunctionalTestScenarioContext.class);
        when(probe.getParentContext()).thenReturn(root);
        when(probe.getTestData()).thenReturn(data);
        when(probe.getCustomValues()).thenReturn(key -> adapter.calculateCustomValue(probe, key));
        // Authentication is handled by BEFTA before request preparation; keep this check offline.
        data.getRequest().getHeaders().clear();

        new DynamicValueInjector(adapter, data, probe).injectDataFromContextBeforeApiCall();

        Map<?, ?> criteria = (Map<?, ?>) data.getRequest().getBody().get("searchCriteria");
        assertThat(criteria.get("caseReferences")).isEqualTo(List.of(CASE_REFERENCE));
        assertThat(criteria.get("CCDCaseTypeIds")).isEqualTo(List.of(caseType));
        if (fixtureId.equals("F-1005_WaitForUpdatedCase")) {
            assertThat(criteria.get("parties")).isEqualTo(List.of(Map.of("addressLine1", "updated Address")));
        } else {
            assertThat(criteria.containsKey("parties")).isFalse();
        }

        ArgumentCaptor<Retryable> policy = ArgumentCaptor.forClass(Retryable.class);
        verify(probe).setRetryableTag(policy.capture());
        verify(root, never()).setRetryableTag(any());
        verify(creation, never()).setRetryableTag(any());
        assertThat(policy.getValue().getDelay()).isEqualTo(3000);
        assertThat(policy.getValue().getMaxAttempts()).isEqualTo(11);
        assertThat(policy.getValue().getStatusCodes()).isEmpty();
        assertThat(policy.getValue().getNonRetryableHttpMethods()).doesNotContain("POST");
        Pattern emptyResults = Pattern.compile(policy.getValue().getMatch().get(0));
        assertThat(emptyResults.matcher("{\"resultInfo\": {\"casesReturned\": 0, \"caseStartRecord\": 1}}").find())
            .isTrue();
        assertThat(emptyResults.matcher("{\"resultInfo\": {\"casesReturned\" : 0 }}").find()).isTrue();
        assertThat(emptyResults.matcher("{\"resultInfo\": {\"casesReturned\": 1}}").find()).isFalse();
        assertThat(emptyResults.matcher("{\"status\":401,\"error\":\"Unauthorized\"}").find()).isFalse();

        Map<String, Object> ready = Map.of(
            "resultInfo", Map.of("casesReturned", 1, "caseStartRecord", 1, "moreResultsToGo", false),
            "results", List.of(Map.of("caseReference", CASE_REFERENCE, "stateId", "CaseCreated")));
        assertThat(MapVerifier.createMapVerifier("body", 20)
                       .verifyMap(data.getExpectedResponse().getBody(), ready).isVerified()).isTrue();
        Map<String, Object> notReady = Map.of(
            "resultInfo", Map.of("casesReturned", 0, "caseStartRecord", 1, "moreResultsToGo", false),
            "results", List.of());
        assertThat(MapVerifier.createMapVerifier("body", 20)
                       .verifyMap(data.getExpectedResponse().getBody(), notReady).isVerified()).isFalse();
    }

    @Test
    void refusesToEnablePollingForCaseCreation() {
        BackEndFunctionalTestScenarioContext context = mock(BackEndFunctionalTestScenarioContext.class);
        HttpTestData data = mock(HttpTestData.class);
        when(context.getTestData()).thenReturn(data);
        when(data.getMethod()).thenReturn("POST");
        when(data.getUri()).thenReturn("/caseworkers/user/jurisdictions/jurisdiction/case-types/type/cases");

        assertThatThrownBy(() -> adapter.calculateCustomValue(
            context, "caseReferenceForGlobalSearchReadiness_CreateCase"))
            .isInstanceOf(FunctionalTestException.class);
        verify(context, never()).setRetryableTag(any());
    }
}
