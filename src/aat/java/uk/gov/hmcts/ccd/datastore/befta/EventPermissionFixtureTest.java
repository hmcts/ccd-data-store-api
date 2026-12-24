package uk.gov.hmcts.ccd.datastore.befta;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import uk.gov.hmcts.befta.data.JsonStoreHttpTestDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventPermissionFixtureTest {
    private static final JsonStoreHttpTestDataSource DATA = new JsonStoreHttpTestDataSource(new String[]{"features"});

    private static final String CASE_REFERENCE =
        "[childContexts][F-131_CreateCase][testData][actualResponse][body][id]}";
    private static final String SETUP_CASE = "${[scenarioContext][parentContext]" + CASE_REFERENCE;
    private static final String SUBMIT_CASE = "${[scenarioContext]" + CASE_REFERENCE;

    @Test
    void missingEventPermissionUsesTheCaseCreator() {
        var create = DATA.getDataForTestCall("S-206_Case_Creation");
        var trigger = DATA.getDataForTestCall("S-206");
        var creationToken = DATA.getDataForTestCall("S-206_Case_Creation_Token_Creation");
        assertEquals(creationToken.getInvokingUser().getUsername(), create.getInvokingUser().getUsername());
        assertEquals(create.getInvokingUser().getUsername(), trigger.getInvokingUser().getUsername());
        assertEquals("EVENT_D", trigger.getRequest().getPathVariables().get("triggerId"));
        assertEquals(422, trigger.getExpectedResponse().getResponseCode());
    }

    @Test
    void legacyV1TokenStillExercisesV2Submission() {
        var token = DATA.getDataForTestCall("S-131.1_Token_Creation");
        var submit = DATA.getDataForTestCall("S-131.1");
        assertEquals(submit.getInvokingUser().getUsername(), token.getInvokingUser().getUsername());
        assertTrue(token.getUri().endsWith("/event-triggers/{etid}/token"));
        assertEquals("application/json", token.getRequest().getHeaders().get("Content-Type"));
        assertEquals("BEFTA_MASTER", token.getRequest().getPathVariables().get("jid"));
        assertEquals("FT_CRUD", token.getRequest().getPathVariables().get("ctid"));
        assertEquals("event1", token.getRequest().getPathVariables().get("etid"));
        assertEquals(200, token.getExpectedResponse().getResponseCode());
        assertEquals("/cases/{caseId}/events", submit.getUri());
        assertEquals(SETUP_CASE, token.getRequest().getPathVariables().get("cid"));
        assertEquals(SUBMIT_CASE, submit.getRequest().getPathVariables().get("caseId"));
        var event = (Map<?, ?>) submit.getRequest().getBody().get("event");
        assertEquals("event1", event.get("id"));
        assertEquals("${[scenarioContext][childContexts][S-131.1_Token_Creation]"
                         + "[testData][actualResponse][body][token]}",
                     submit.getRequest().getBody().get("event_token"));
        assertEquals(404, submit.getExpectedResponse().getResponseCode());
    }

    @Test
    void bothV2ScenariosAuthenticateTheSubmittingUserInTheBackground() throws IOException {
        String path = "/features/F-131A - V2 event submission after permission revocation/F-131A.feature";
        String spec = "submitting as the master caseworker";
        try (var stream = getClass().getResourceAsStream(path)) {
            String feature = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            String background = feature.substring(feature.indexOf("Background:"), feature.indexOf("@S-131A.1"));
            assertTrue(background.lines().map(String::trim).anyMatch(("And a user [" + spec + "]")::equals));
        }
        for (String scenario : List.of("S-131A.1", "S-131A.2")) {
            assertTrue(DATA.getDataForTestCall(scenario).meetsSpec(spec), scenario);
        }
    }

    @Test
    void v2SubmissionUsesTokenIssuedBeforeCaseRoleRevocation() {
        var grant = DATA.getDataForTestCall("F-131A_Grant");
        var start = DATA.getDataForTestCall("F-131A_StartV2");
        var revoke = DATA.getDataForTestCall("F-131A_Revoke");
        var submit = DATA.getDataForTestCall("S-131A.1");
        String user = submit.getInvokingUser().getUsername();
        assertEquals(user, grant.getUsers().get("caseworker").getUsername());
        assertEquals(user, revoke.getUsers().get("caseworker").getUsername());
        assertEquals(user, start.getInvokingUser().getUsername());
        assertEquals("POST", grant.getMethod());
        assertEquals("DELETE", revoke.getMethod());
        assertEquals("/case-users", grant.getUri());
        assertEquals(grant.getUri(), revoke.getUri());
        var assignments = List.of(Map.of(
            "case_id", SETUP_CASE,
            "case_role", "[CR-1]",
            "user_id", "${[scenarioContext][testData][users][caseworker][id]}"));
        assertEquals(assignments, grant.getRequest().getBody().get("case_users"));
        assertEquals(assignments, revoke.getRequest().getBody().get("case_users"));
        assertEquals(201, grant.getExpectedResponse().getResponseCode());
        assertEquals(200, revoke.getExpectedResponse().getResponseCode());
        assertEquals(SETUP_CASE, start.getRequest().getPathVariables().get("caseId"));
        assertEquals(SUBMIT_CASE, submit.getRequest().getPathVariables().get("caseId"));
        assertEquals("/cases/{caseId}/event-triggers/{etid}", start.getUri());
        assertEquals("event1", start.getRequest().getPathVariables().get("etid"));
        assertEquals(200, start.getExpectedResponse().getResponseCode());
        assertEquals("/cases/{caseId}/events", submit.getUri());
        assertEquals("${[scenarioContext][childContexts][F-131A_StartV2][testData][actualResponse][body][token]}",
                     submit.getRequest().getBody().get("event_token"));
        assertEquals(404, submit.getExpectedResponse().getResponseCode());
        assertEquals("No event found", submit.getExpectedResponse().getBody().get("message"));
    }

    @Test
    void retainedRoleUsesTheSameV2SubmissionAndExpectsTheUpdatedField() {
        var denied = DATA.getDataForTestCall("S-131A.1");
        var allowed = DATA.getDataForTestCall("S-131A.2");
        assertEquals(denied.getInvokingUser().getUsername(), allowed.getInvokingUser().getUsername());
        assertEquals(denied.getUri(), allowed.getUri());
        assertEquals(denied.getMethod(), allowed.getMethod());
        assertEquals(denied.getRequest().getPathVariables(), allowed.getRequest().getPathVariables());
        assertEquals(denied.getRequest().getBody(), allowed.getRequest().getBody());
        assertEquals(201, allowed.getExpectedResponse().getResponseCode());
        var data = (Map<?, ?>) allowed.getExpectedResponse().getBody().get("data");
        assertEquals("value4", data.get("TextField4"));
    }
}
