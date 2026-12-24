package uk.gov.hmcts.ccd.v2.external.controller;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import uk.gov.hmcts.ccd.MockUtils;
import uk.gov.hmcts.ccd.WireMockBaseTest;
import uk.gov.hmcts.ccd.data.casedetails.SecurityClassification;
import uk.gov.hmcts.ccd.domain.model.casedataaccesscontrol.AccessProfile;
import uk.gov.hmcts.ccd.domain.model.definition.CaseDetails;
import uk.gov.hmcts.ccd.domain.model.definition.CaseTypeDefinition;
import uk.gov.hmcts.ccd.domain.service.casedataaccesscontrol.CaseDataAccessControl;
import uk.gov.hmcts.ccd.domain.service.casedataaccesscontrol.NoCacheCaseDataAccessControl;
import uk.gov.hmcts.ccd.domain.service.common.AccessControlService;
import uk.gov.hmcts.ccd.v2.V2;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static uk.gov.hmcts.ccd.domain.service.common.AccessControlService.CAN_CREATE;
import static uk.gov.hmcts.ccd.domain.service.common.AccessControlService.CAN_READ;

@TestPropertySource(properties = "enable-attribute-based-access-control=true")
@Sql(statements = """
    INSERT INTO case_data (id, case_type_id, jurisdiction, state, security_classification,
                           data, data_classification, reference, created_date, last_modified,
                           last_state_modified_date)
    VALUES (30, 'BEFTA_CASETYPE_3_1', 'BEFTA_JURISDICTION_3', 'TODO', 'PUBLIC',
            '{}', '{}', '1504259907353529', now(), now(), now());
    """)
class StartEventPermissionIT extends WireMockBaseTest {
    private static final String CASEWORKER_ROLE = "caseworker-befta_jurisdiction_3";
    private MockMvc mvc;
    private CaseTypeDefinition caseType;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @MockitoSpyBean
    private AccessControlService accessControlService;

    @MockitoBean
    private CaseDataAccessControl caseDataAccessControl;

    @MockitoBean
    private NoCacheCaseDataAccessControl responseAccess;

    @BeforeEach
    void setUp() throws Exception {
        MockUtils.setSecurityAuthorities(authentication, CASEWORKER_ROLE);
        stubFor(WireMock.get(urlPathEqualTo("/o/userinfo")).willReturn(okJson("""
            {"uid":"123","sub":"user1@example.com","given_name":"Test","family_name":"User","roles":["%s"]}
            """.formatted(CASEWORKER_ROLE))));
        stubFor(WireMock.post(urlPathEqualTo("/audit/caseAction")).willReturn(okJson("{}")));
        when(caseDataAccessControl.getUserClassifications(any(CaseDetails.class)))
            .thenReturn(Set.of(SecurityClassification.PUBLIC));

        var resource = new ClassPathResource("tests/BEFTA-CASETYPE-3-1-payload.json");
        var definition = objectMapper.readTree(resource.getContentAsString(StandardCharsets.UTF_8));
        for (var event : definition.path("events")) {
            if ("EVENT_D".equals(event.path("id").asText())) {
                ((ArrayNode) event.path("acls")).addObject()
                    .put("role", "[CR-1]").put("create", true).put("read", false)
                    .put("update", false).put("delete", false);
            }
        }
        String payload = definition.toString();
        caseType = mapper.readValue(payload, CaseTypeDefinition.class);
        stubFor(WireMock.get(urlPathEqualTo("/api/data/case-type/BEFTA_CASETYPE_3_1")).willReturn(okJson(payload)));
        mvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @Test
    void returns422WhenUserCannotCreateTheEvent() throws Exception {
        var profiles = withCaseAccess(false);
        assertTrue(accessControlService.canAccessCaseTypeWithCriteria(caseType, profiles, CAN_READ));
        assertTrue(accessControlService.canAccessCaseEventWithCriteria(
            "START_PROGRESS", caseType.getEvents(), profiles, CAN_CREATE));
        assertFalse(accessControlService.canAccessCaseEventWithCriteria(
            "EVENT_D", caseType.getEvents(), profiles, CAN_CREATE));

        retrieveTrigger("START_PROGRESS").andExpect(status().isOk());
        retrieveTrigger("UNKNOWN_EVENT").andExpect(status().isNotFound());
        retrieveTrigger("EVENT_D")
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.message").value("The user does not have permission to start this event"))
            .andExpect(jsonPath("$.token").doesNotExist());
    }

    @Test
    void legacyTokenDoesNotGrantPermissionToSubmitAnEvent() throws Exception {
        var profiles = withCaseAccess(false);
        submitWithLegacyToken("EVENT_D")
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.message").value("No event found"));
        verify(accessControlService).canAccessCaseEventWithCriteria(eq("EVENT_D"), any(), eq(profiles), eq(CAN_CREATE));
    }

    @Test
    void legacyTokenAllowsSubmissionOfAnAuthorisedEvent() throws Exception {
        withCaseAccess(false);
        submitWithLegacyToken("START_PROGRESS")
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.state").value("IN_PROGRESS"));
    }

    @Test
    void v2TokenDoesNotPreserveRevokedEventPermission() throws Exception {
        String token = startV2WithTemporaryRole();
        var profiles = withCaseAccess(false);
        submitV2("EVENT_D", token)
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.message").value("No event found"));
        verify(accessControlService).canAccessCaseEventWithCriteria(eq("EVENT_D"), any(), eq(profiles), eq(CAN_CREATE));
    }

    @Test
    void v2TokenAllowsSubmissionWhileTemporaryRoleRemainsAssigned() throws Exception {
        String token = startV2WithTemporaryRole();
        submitV2("EVENT_D", token).andExpect(status().isCreated());
    }

    private String startV2WithTemporaryRole() throws Exception {
        stubProfiles(Set.of(profile(CASEWORKER_ROLE, false), profile("[CR-1]", false)));
        var response = retrieveTrigger("EVENT_D")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andReturn().getResponse();
        return mapper.readTree(response.getContentAsString()).get("token").asText();
    }

    private ResultActions submitWithLegacyToken(String eventId) throws Exception {
        var response = mvc.perform(get("/caseworkers/123/jurisdictions/BEFTA_JURISDICTION_3"
                + "/case-types/BEFTA_CASETYPE_3_1/cases/{id}/event-triggers/{event}/token", REFERENCE, eventId)
                .header("Authorization", "Bearer user1").contentType("application/json"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.event_id").value(eventId))
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andReturn().getResponse();
        String token = mapper.readTree(response.getContentAsString()).get("token").asText();

        return submitV2(eventId, token);
    }

    private ResultActions submitV2(String eventId, String token) throws Exception {
        clearInvocations(accessControlService);
        return mvc.perform(post("/cases/{id}/events", REFERENCE)
                .header("Authorization", "Bearer user1")
                .header(V2.EXPERIMENTAL_HEADER, "true")
                .contentType("application/json")
                .accept(V2.MediaType.CREATE_EVENT)
                .content("""
                    {"event":{"id":"%s"},"event_token":"%s","data":{}}
                    """.formatted(eventId, token)));
    }

    @Test
    void returns404ForKnownEventOnCaseTheUserCannotSee() throws Exception {
        withCaseAccess(false);
        when(caseDataAccessControl.getUserClassifications(any(CaseDetails.class))).thenReturn(Set.of());

        retrieveTrigger("EVENT_D").andExpect(status().isNotFound());
    }

    @Test
    void returns422WhenCaseAccessIsReadOnly() throws Exception {
        withCaseAccess(true);

        retrieveTrigger("START_PROGRESS")
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.message").value("The user does not have permission to start this event"));
    }

    @Test
    void reportsInvalidStateBeforeResolvingEventPermissions() throws Exception {
        retrieveTrigger("STOP_PROGRESS")
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.message").value("The case status did not qualify for the event"));

        verify(caseDataAccessControl, never()).generateAccessProfilesByCaseReference(REFERENCE);
    }

    @Test
    void preservesStateValidationWhenTheCaseFailsClassification() throws Exception {
        when(caseDataAccessControl.getUserClassifications(any(CaseDetails.class))).thenReturn(Set.of());

        retrieveTrigger("STOP_PROGRESS")
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.message").value("The case status did not qualify for the event"));
    }

    private Set<AccessProfile> withCaseAccess(boolean readOnly) {
        Set<AccessProfile> profiles = Set.of(profile(CASEWORKER_ROLE, readOnly));
        stubProfiles(profiles);
        return profiles;
    }

    private AccessProfile profile(String role, boolean readOnly) {
        return AccessProfile.builder().accessProfile(role).readOnly(readOnly).securityClassification("PUBLIC").build();
    }

    private void stubProfiles(Set<AccessProfile> profiles) {
        when(caseDataAccessControl.generateAccessProfilesByCaseReference(REFERENCE)).thenReturn(profiles);
        when(responseAccess.generateAccessProfilesByCaseDetails(any())).thenReturn(profiles);
        when(responseAccess.getUserClassifications(any(CaseDetails.class), any()))
            .thenReturn(Set.of(SecurityClassification.PUBLIC));
    }

    private ResultActions retrieveTrigger(String event) throws Exception {
        return mvc.perform(get("/cases/{id}/event-triggers/{event}", REFERENCE, event)
            .header("Authorization", "Bearer user1").accept(V2.MediaType.START_EVENT));
    }
}
