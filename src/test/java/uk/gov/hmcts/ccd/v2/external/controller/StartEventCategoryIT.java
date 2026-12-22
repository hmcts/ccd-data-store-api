package uk.gov.hmcts.ccd.v2.external.controller;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import uk.gov.hmcts.ccd.MockUtils;
import uk.gov.hmcts.ccd.WireMockBaseTest;
import uk.gov.hmcts.ccd.domain.model.casedataaccesscontrol.enums.Classification;
import uk.gov.hmcts.ccd.domain.model.casedataaccesscontrol.enums.GrantType;
import uk.gov.hmcts.ccd.v2.V2;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static uk.gov.hmcts.ccd.test.RoleAssignmentsHelper.GET_ROLE_ASSIGNMENTS_PREFIX;
import static uk.gov.hmcts.ccd.test.RoleAssignmentsHelper.caseTypeRoleAssignmentJson;
import static uk.gov.hmcts.ccd.test.RoleAssignmentsHelper.roleAssignmentResponseJson;

@TestPropertySource(properties = {"enable-attribute-based-access-control=true",
    "enable-pseudo-role-assignments-generation=false"})
@Sql(statements = """
    INSERT INTO case_data (id, case_type_id, jurisdiction, state, security_classification,
                           data, data_classification, reference, created_date, last_modified,
                           last_state_modified_date)
    VALUES (30, 'BEFTA_CASETYPE_3_1', 'BEFTA_JURISDICTION_3', 'TODO', 'PUBLIC',
            '{"CaseAccessCategory":"ORIGINAL"}', '{}', '1504259907353529', now(), now(), now());
    """)
class StartEventCategoryIT extends WireMockBaseTest {
    private static final String ROLE = "caseworker-befta_jurisdiction_3";

    @Autowired
    private WebApplicationContext context;

    @ParameterizedTest
    @CsvSource({"ORIGINAL, TextField, TextAreaField", "OTHER, TextAreaField, TextField", ", , TextField"})
    void filtersCallbackFieldsByResultingCategory(String category, String visible, String hidden) throws Exception {
        MockUtils.setSecurityAuthorities(authentication, ROLE);
        stubUserInfo("123", ROLE);
        String assignment = caseTypeRoleAssignmentJson("123", ROLE, REFERENCE, "BEFTA_JURISDICTION_3",
            "BEFTA_CASETYPE_3_1", Classification.PUBLIC, GrantType.STANDARD);
        stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlPathEqualTo(GET_ROLE_ASSIGNMENTS_PREFIX + "123"))
            .willReturn(okJson(roleAssignmentResponseJson(assignment))));
        stubDefinition();

        var data = mapper.createObjectNode().put("TextField", "original").put("TextAreaField", "other")
            .put("NumberField", "42");
        if (category != null) {
            data.put("CaseAccessCategory", category);
        }
        stubFor(post(urlPathEqualTo("/about-to-start"))
            .willReturn(okJson(mapper.createObjectNode().set("data", data).toString())));

        var result = MockMvcBuilders.webAppContextSetup(context).build()
            .perform(get("/cases/{id}/event-triggers/START_PROGRESS", REFERENCE)
                .header("Authorization", "Bearer user1").accept(V2.MediaType.START_EVENT))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.case_details.case_data.NumberField").exists())
            .andExpect(jsonPath("$.case_details.case_data." + hidden).doesNotExist())
            .andExpect(jsonPath("$.case_details.data_classification." + hidden).doesNotExist());
        if (visible != null) {
            result.andExpect(jsonPath("$.case_details.case_data." + visible).exists())
                .andExpect(jsonPath("$.case_details.data_classification." + visible).exists());
        } else {
            result.andExpect(jsonPath("$.case_details.case_data.TextAreaField").doesNotExist())
                .andExpect(jsonPath("$.case_details.data_classification.TextAreaField").doesNotExist());
        }
    }

    private void stubDefinition() throws Exception {
        var resource = new ClassPathResource("tests/BEFTA-CASETYPE-3-1-payload.json");
        var definition = (ObjectNode) mapper.readTree(resource.getContentAsByteArray());
        var mappings = definition.putArray("roleToAccessProfiles");
        mappings.addObject().put("role_name", ROLE).put("access_profiles", ROLE).put("disabled", false);
        var fields = definition.withArray("case_fields");
        ObjectNode category = ((ObjectNode) fields.get(0)).deepCopy().put("id", "CaseAccessCategory");
        fields.add(category);
        for (var field : fields) {
            String id = field.get("id").asText();
            if ("TextField".equals(id) || "TextAreaField".equals(id)) {
                mappings.addObject().put("role_name", ROLE).put("access_profiles", id).put("disabled", false)
                    .put("case_access_categories", "TextField".equals(id) ? "ORIGINAL" : "OTHER");
                ((ObjectNode) field.get("acls").get(0)).put("role", id);
            }
        }
        for (var event : definition.get("events")) {
            if ("START_PROGRESS".equals(event.get("id").asText())) {
                // Only the original category grants permission to start the event.
                ((ObjectNode) event).putArray("acls").addObject().put("role", "TextField")
                    .put("create", true).put("read", true).put("update", false).put("delete", false);
                ((ObjectNode) event).put("callback_url_about_to_start_event", hostUrl + "/about-to-start");
            }
        }
        stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(
            urlPathEqualTo("/api/data/case-type/BEFTA_CASETYPE_3_1")).willReturn(okJson(definition.toString())));
    }
}
