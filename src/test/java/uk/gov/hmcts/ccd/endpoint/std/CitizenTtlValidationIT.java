package uk.gov.hmcts.ccd.endpoint.std;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.client.WireMock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import uk.gov.hmcts.ccd.MockUtils;
import uk.gov.hmcts.ccd.WireMockBaseTest;
import uk.gov.hmcts.ccd.domain.service.common.AccessControlService;

import java.time.LocalDate;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static uk.gov.hmcts.ccd.ApplicationParams.encodeBase64;
import static uk.gov.hmcts.ccd.TestFixtures.fromFileAsString;
import static uk.gov.hmcts.ccd.domain.service.common.AccessControlService.CAN_READ;

class CitizenTtlValidationIT extends WireMockBaseTest {
    private static final String USER_ID = "123";
    private static final String JURISDICTION = "BEFTA_MASTER";
    private static final String CASE_TYPE = "FT_TTL_v2";
    private static final String VALIDATE = "/citizens/{uid}/jurisdictions/{jid}/case-types/{ctid}/validate";
    private static final String UPPERCASE_EVENT = "updateWithMidEventTTLToUpper";
    private static final String MISSING_EVENT = "updateWithMidEventTTLMissing";
    private static final String CALLBACK = "/event-callback/citizen-ttl";

    @MockitoSpyBean
    private AccessControlService accessControlService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp(WebApplicationContext context) {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        wireMockServer.resetAll();
        MockUtils.setSecurityAuthorities("CitizenToken", authentication, MockUtils.ROLE_CITIZEN);
        stubUserInfo(USER_ID, MockUtils.ROLE_CITIZEN);
        stubFor(get(urlPathEqualTo("/api/user-role"))
            .withQueryParam("role", equalTo(encodeBase64(MockUtils.ROLE_CITIZEN)))
            .willReturn(okJson("""
                {"role":"citizen","security_classification":"PUBLIC"}
                """)));
        stubFor(get(urlEqualTo("/api/data/case-type/" + CASE_TYPE))
            .willReturn(okJson(fromFileAsString("tests/citizen-ttl-validation.json"))));
    }

    @Test
    void shouldAcceptRemovalOfNullSuspendedAndPreserveOverrideForCitizen() throws Exception {
        ObjectNode submittedTtl = ttl(null, LocalDate.now().plusYears(10).toString());
        ObjectNode callbackTtl = submittedTtl.deepCopy().without("Suspended");

        assertCitizenValidation(UPPERCASE_EVENT, submittedTtl, callbackTtl);
    }

    @ParameterizedTest(name = "Accept {0} to {1} and omit the null OverrideTTL")
    @CsvSource({"No, NO", "Yes, YES"})
    void shouldAcceptUppercaseSuspendedAndRemovalOfNullOverrideForCitizen(String input, String uppercase)
        throws Exception {
        ObjectNode submittedTtl = ttl(input, null);
        ObjectNode callbackTtl = submittedTtl.deepCopy().put("Suspended", uppercase).without("OverrideTTL");

        assertCitizenValidation(UPPERCASE_EVENT, submittedTtl, callbackTtl);
    }

    @Test
    void shouldRestoreTtlOmittedByCallbackBeforeFilteringCitizenResponse() throws Exception {
        assertCitizenValidation(MISSING_EVENT, ttl("No", null), null);
    }

    private ObjectNode ttl(String suspended, String override) {
        return mapper.createObjectNode()
            .put("SystemTTL", LocalDate.now().plusDays(20).toString())
            .put("OverrideTTL", override)
            .put("Suspended", suspended);
    }

    private void stubMidEventCallback(String eventId, String pageId, ObjectNode callbackTtl) {
        stubFor(get(urlPathEqualTo("/api/display/wizard-page-structure/case-types/" + CASE_TYPE
            + "/event-triggers/" + eventId))
            .willReturn(okJson("""
                {"wizard_pages":[{"id":"%s","order":1,"callback_url_mid_event":"%s"}]}
                """.formatted(pageId, hostUrl + CALLBACK))));

        ObjectNode callback = mapper.createObjectNode();
        ObjectNode callbackData = callback.putObject("data").put("TextField", "After callback");
        if (callbackTtl != null) {
            callbackData.set("TTL", callbackTtl);
        }
        stubFor(WireMock.post(urlEqualTo(CALLBACK)).willReturn(okJson(callback.toString())));
    }

    private void assertCitizenValidation(String eventId, ObjectNode submittedTtl, ObjectNode callbackTtl)
        throws Exception {
        String pageId = eventId + "SingleFormPage";
        stubMidEventCallback(eventId, pageId, callbackTtl);

        ObjectNode request = mapper.createObjectNode();
        request.putObject("event").put("id", eventId);
        request.put("event_token", generateEventTokenNewCase(USER_ID, JURISDICTION, CASE_TYPE, eventId));
        request.putObject("data").put("TextField", "Before callback").set("TTL", submittedTtl);

        var result = mockMvc.perform(post(VALIDATE, USER_ID, JURISDICTION, CASE_TYPE)
                .param("pageId", pageId)
                .contentType(JSON_CONTENT_TYPE)
                .content(request.toString()))
            .andExpect(status().isOk())
            .andReturn();

        var calls = wireMockServer.findAll(postRequestedFor(urlEqualTo(CALLBACK)));
        assertThat(calls).hasSize(1);
        JsonNode callbackRequest = mapper.readTree(calls.get(0).getBody());
        assertThat(callbackRequest.path("event_id").asText()).isEqualTo(eventId);
        assertThat(callbackRequest.at("/case_details/case_data")).isEqualTo(request.get("data"));

        // An omitted TTL must be restored before CCD filters out fields the citizen cannot read.
        ArgumentCaptor<JsonNode> validatedData = ArgumentCaptor.forClass(JsonNode.class);
        verify(accessControlService).filterCaseFieldsByAccess(
            validatedData.capture(), anyList(), anySet(), eq(CAN_READ), eq(false));
        assertThat(validatedData.getValue().get("TTL")).isEqualTo(callbackTtl == null ? submittedTtl : callbackTtl);
        assertThat(mapper.readTree(result.getResponse().getContentAsByteArray()))
            .isEqualTo(mapper.readTree("""
                {"data":{"TextField":"After callback"}}
                """));
    }
}
