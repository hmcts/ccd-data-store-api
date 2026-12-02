package uk.gov.hmcts.ccd.datastore.befta;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import uk.gov.hmcts.befta.TestAutomationAdapter;
import uk.gov.hmcts.befta.data.HttpTestData;
import uk.gov.hmcts.befta.data.HttpTestDataSource;
import uk.gov.hmcts.befta.data.UserData;
import uk.gov.hmcts.befta.factory.HttpTestDataSourceFactory;
import uk.gov.hmcts.befta.player.BackEndFunctionalTestScenarioContext;
import uk.gov.hmcts.befta.util.DynamicValueInjector;
import uk.gov.hmcts.befta.util.MapVerifier;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CaseworkerReadResponseTest {

    private static final String CREATOR_ID = "6ea8cd61-7b38-4ed7-82bb-1a926d4ea914";
    private static final HttpTestDataSource DATA_SOURCE =
        HttpTestDataSourceFactory.createHttpTestDataSource(new String[]{"features"});

    @Test
    void documentsRequireTheSinglePrintableDocumentWithItsMetadata() {
        Map<String, Object> expected = DATA_SOURCE.getDataForTestCall("S-152.1").getExpectedResponse().getBody();
        Map<String, Object> document = Map.of(
            "url", "http://localhost:3453/print/jurisdictions/AUTOTEST1/case-types/MasterCaseType/cases/"
                + "1234567890123456",
            "name", "CCD Print",
            "type", "CCD Print Type",
            "description", "Printing for CCD");

        assertMatches(expected, List.of(document), true);
        assertMatches(expected, List.of(), false);
        assertMatches(expected, List.of(document, document), false);
        assertMatches(expected, List.of(Map.of("name", "CCD Print")), false);
        Map<String, Object> wrongDocument = new HashMap<>(document);
        wrongDocument.put("name", "Unrelated document");
        assertMatches(expected, List.of(wrongDocument), false);
    }

    @Test
    void eventsRequireTheCreationAuditForTheSeededCaseAndUser() throws Exception {
        HttpTestData data = DATA_SOURCE.getDataForTestCall("S-153.1");
        BackEndFunctionalTestScenarioContext context = mock(BackEndFunctionalTestScenarioContext.class);
        BackEndFunctionalTestScenarioContext creation = mock(BackEndFunctionalTestScenarioContext.class);
        HttpTestData creationData = mock(HttpTestData.class);
        UserData creator = new UserData();
        creator.setId(CREATOR_ID);
        when(context.getChildContexts()).thenReturn(Map.of("Standard_Full_Case_Creation_Data", creation));
        when(creation.getTestData()).thenReturn(creationData);
        when(creationData.getUsers()).thenReturn(new LinkedHashMap<>(Map.of("invokingUser", creator)));

        new DynamicValueInjector(mock(TestAutomationAdapter.class), data, context)
            .injectDataFromContextAfterApiCall();

        Map<String, Object> event = new ObjectMapper().readValue("""
            {
              "id": "CREATE", "summary": "", "description": "",
              "user_id": "6ea8cd61-7b38-4ed7-82bb-1a926d4ea914",
              "user_last_name": "Caseworker", "user_first_name": "Test",
              "event_name": "Create a new case", "created_date": "2026-12-01T10:15:30.123456",
              "case_type_id": "AAT_AUTH_15", "case_type_version": 3,
              "state_id": "TODO", "state_name": "To do",
              "data": null, "data_classification": null, "security_classification": "PUBLIC",
              "significant_item": null, "proxied_by": null,
              "proxied_by_last_name": null, "proxied_by_first_name": null
            }
            """, new TypeReference<>() { });
        Map<String, Object> expected = data.getExpectedResponse().getBody();

        assertMatches(expected, List.of(event), true);
        assertMatches(expected, List.of(), false);
        assertMatches(expected, List.of(event, event), false);
        assertMatches(expected, List.of(Map.of("id", "CREATE")), false);
        assertRejectsEventWith(expected, event, "id", "UPDATE");
        assertRejectsEventWith(expected, event, "user_id", "another-user");
        assertRejectsEventWith(expected, event, "created_date", "not-a-timestamp");
        assertRejectsEventWith(expected, event, "case_type_id", "ANOTHER_CASE_TYPE");
        assertRejectsEventWith(expected, event, "state_id", "CLOSED");
        assertRejectsEventWith(expected, event, "data", Map.of("TextField", "Unexpected case data"));
    }

    private void assertRejectsEventWith(Map<String, Object> expected, Map<String, Object> event,
                                       String field, Object value) {
        Map<String, Object> invalid = new HashMap<>(event);
        invalid.put(field, value);
        assertMatches(expected, List.of(invalid), false);
    }

    private void assertMatches(Map<String, Object> expected, List<?> actual, boolean matches) {
        var result = MapVerifier.createMapVerifier("body", 20).verifyMap(expected, Map.of("arrayInMap", actual));
        assertThat(result.isVerified()).as("Response verification issues: %s", result.getAllIssues())
            .isEqualTo(matches);
    }
}
