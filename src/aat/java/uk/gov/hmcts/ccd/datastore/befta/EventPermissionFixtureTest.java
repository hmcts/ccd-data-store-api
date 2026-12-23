package uk.gov.hmcts.ccd.datastore.befta;

import org.junit.jupiter.api.Test;
import uk.gov.hmcts.befta.data.JsonStoreHttpTestDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventPermissionFixtureTest {
    private static final JsonStoreHttpTestDataSource DATA = new JsonStoreHttpTestDataSource(new String[]{"features"});

    @Test
    void missingEventPermissionUsesTheCaseCreator() {
        var create = DATA.getDataForTestCall("S-206_Case_Creation");
        var trigger = DATA.getDataForTestCall("S-206");
        var creationToken = DATA.getDataForTestCall("S-206_Case_Creation_Token_Creation");
        assertEquals(creationToken.getInvokingUser().getUsername(), create.getInvokingUser().getUsername());
        assertTrue(create.getInvokingUser().getPassword().equals(trigger.getInvokingUser().getPassword()));
        assertEquals(create.getInvokingUser().getUsername(), trigger.getInvokingUser().getUsername());
        assertEquals("EVENT_D", trigger.getRequest().getPathVariables().get("triggerId"));
        assertEquals(422, trigger.getExpectedResponse().getResponseCode());
    }

    @Test
    void missingCreateAccessStillExercisesEventSubmission() {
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
        assertEquals(404, submit.getExpectedResponse().getResponseCode());
    }
}
