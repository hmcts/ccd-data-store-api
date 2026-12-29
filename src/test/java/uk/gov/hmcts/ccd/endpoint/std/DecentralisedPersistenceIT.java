package uk.gov.hmcts.ccd.endpoint.std;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import uk.gov.hmcts.ccd.MockUtils;
import uk.gov.hmcts.ccd.WireMockBaseTest;
import uk.gov.hmcts.ccd.config.JacksonUtils;
import uk.gov.hmcts.ccd.endpoint.CallbackTestData;
import uk.gov.hmcts.ccd.domain.model.std.CaseDataContent;
import uk.gov.hmcts.ccd.domain.model.std.AuditEvent;

import jakarta.inject.Inject;
import java.io.IOException;
import java.util.List;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.exactly;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static uk.gov.hmcts.ccd.auditlog.AuditInterceptor.REQUEST_ID;
import static uk.gov.hmcts.ccd.domain.model.std.EventBuilder.anEvent;
import static uk.gov.hmcts.ccd.domain.service.common.TestBuildersUtil.CaseDataContentBuilder.newCaseDataContent;
import static uk.gov.hmcts.ccd.v2.V2.EXPERIMENTAL_HEADER;
import static uk.gov.hmcts.ccd.test.RoleAssignmentsHelper.roleAssignmentResponseJson;
import static uk.gov.hmcts.ccd.test.RoleAssignmentsHelper.userRoleAssignmentJson;

/**
 * Integration test for decentralised data persistence feature.
 * Tests the routing of case creation events to external services via ServicePersistenceAPI.
 */
@TestPropertySource(properties = {
    "ccd.decentralised.case-type-service-urls[PCS]=http://localhost:${wiremock.server.port}"
})
public class DecentralisedPersistenceIT extends WireMockBaseTest {

    private static final String DECENTRALISED_CASE_TYPE_ID = "PCS";
    private static final String JURISDICTION_ID = "PROBATE";
    private static final String USER_ID = "123";
    private static final String CREATE_CASE_EVENT_ID = "CREATE-CASE";
    private static final String SERVICE_PERSISTENCE_API_PATH = "/ccd-persistence/cases";
    private static final String CASE_DATA_FIELD = "case_data";

    private static final String DATA_JSON_STRING = """
        {
          "PersonFirstName": "ccd-George",
          "PersonLastName": "Roof",
          "PersonAddress": {
            "Country": "Wales",
            "Postcode": "WB11DDF",
            "AddressLine1": "Flat 9",
            "AddressLine2": "2 Hubble Avenue",
            "AddressLine3": "ButtonVille"
          }
        }
        """;

    @Inject
    private WebApplicationContext wac;
    private MockMvc mockMvc;
    private JdbcTemplate jdbcTemplate;
    private JsonNode data;

    @BeforeEach
    public void setUp() throws IOException {
        data = mapper.readTree(DATA_JSON_STRING);

        MockUtils.setSecurityAuthorities(authentication,
            MockUtils.ROLE_TEST_PUBLIC,
            MockUtils.ROLE_CASEWORKER_PUBLIC);

        stubUserInfo(USER_ID);


        mockMvc = MockMvcBuilders.webAppContextSetup(wac).build();
        jdbcTemplate = new JdbcTemplate(db);

        // Stub the case type definition API to return our decentralised case type
        stubFor(WireMock.get(urlMatching("/api/data/case-type/" + DECENTRALISED_CASE_TYPE_ID))
            .willReturn(okJson(getTestDefinition(wiremockPort, DECENTRALISED_CASE_TYPE_ID)).withStatus(200)));
    }

    @AfterEach
    public void tearDown() {
        wireMockServer.resetAll();
    }

    @Test
    public void test1_shouldInvokeServicePersistenceAPIWhenCreatingDecentralisedCase() throws Exception {
        // GIVEN: A decentralised case type with a configured service URL
        final var url = String.format("/caseworkers/%s/jurisdictions/%s/case-types/%s/cases",
            USER_ID, JURISDICTION_ID, DECENTRALISED_CASE_TYPE_ID);

        final var caseDetailsToSave = newCaseDataContent().build();
        caseDetailsToSave.setEvent(anEvent().withEventId(CREATE_CASE_EVENT_ID).build());
        caseDetailsToSave.setData(JacksonUtils.convertValue(data));
        caseDetailsToSave.setToken(generateEventTokenNewCase(USER_ID, JURISDICTION_ID,
            DECENTRALISED_CASE_TYPE_ID, CREATE_CASE_EVENT_ID));

        final String responseBodyTemplate = """
            {
                "errors": [],
                "warnings": [],
                "case_details": {
                    "id": {{jsonPath request.body '$.case_details.id'}},
                    "case_type_id": "{{jsonPath request.body '$.case_details.case_type_id'}}",
                    "jurisdiction": "{{jsonPath request.body '$.case_details.jurisdiction'}}",
                    "state": "{{jsonPath request.body '$.case_details.state'}}",
                    "version": 1,
                    "security_classification": "PUBLIC",
                    "case_data": {
                      "PersonFirstName": "ccd-George",
                      "PersonLastName": "Roof",
                      "PersonAddress": {
                        "Country": "Wales",
                        "Postcode": "WB11DDF",
                        "AddressLine1": "Flat 9",
                        "AddressLine2": "2 Hubble Avenue",
                        "AddressLine3": "ButtonVille"
                      }
                    }
                },
                "revision": 1
            }
            """;

        // WHEN: We stub the ServicePersistenceAPI to return a successful response using a dynamic template
        stubFor(WireMock.post(urlEqualTo(SERVICE_PERSISTENCE_API_PATH))
            .withHeader("Idempotency-Key", matching(".*"))
            .willReturn(aResponse()
                .withStatus(201)
                .withHeader("Content-Type", "application/json")
                .withBody(responseBodyTemplate)
                .withTransformers("response-template"))); // Enable response templating

        // AND: We create a case via CCD's API
        final var mvcResult = mockMvc.perform(post(url)
            .contentType(JSON_CONTENT_TYPE)
            .content(mapper.writeValueAsBytes(caseDetailsToSave))
        ).andReturn();

        // THEN: The request should succeed
        assertThat(mvcResult.getResponse().getStatus()).as("Expected successful case creation").isEqualTo(201);

        // AND: Extract and store the case reference for use in subsequent tests
        final var responseJson = mapper.readTree(mvcResult.getResponse().getContentAsString());

        // Extract the case reference from the response - it's in the 'id' field at the top level
        JsonNode referenceNode = responseJson.get("id");
        assertThat(referenceNode).as("Case reference should be present in response").isNotNull();

        // AND: The response should contain the case data from the decentralised service
        final var actualResponseData = extractCaseDataFromResponse(mvcResult);
        final var expectedResponseDataNode = mapper.readTree(DATA_JSON_STRING);
        final var expectedAddress = JacksonUtils.convertJsonNode(expectedResponseDataNode.get("PersonAddress"));

        assertThat(actualResponseData)
            .as("Response should contain case data from decentralised service (only readable fields)")
            .containsEntry("PersonLastName", expectedResponseDataNode.get("PersonLastName").asText())
            .containsEntry("PersonAddress", expectedAddress);

        // AND: The ServicePersistenceAPI should have been called exactly once
        verify(postRequestedFor(urlEqualTo(SERVICE_PERSISTENCE_API_PATH))
            .withHeader("Idempotency-Key", matching(".*")));

        // AND: A case pointer should be created in the local database
        final var casePointers = jdbcTemplate.query("SELECT * FROM case_data", this::mapCaseData);
        assertThat(casePointers).as("Expected exactly one case pointer in local database").hasSize(1);

        final var casePointer = casePointers.getFirst();
        assertThat(casePointer.getCaseTypeId())
            .as("Case pointer should have correct case type")
            .isEqualTo(DECENTRALISED_CASE_TYPE_ID);
        assertThat(casePointer.getData()).as("Case pointer should have empty data").isEmpty();
        assertThat(casePointer.getState()).as("Case pointer should be in empty state").isEmpty();
        assertThat(casePointer.getReference()).as("Case pointer should have a reference").isNotNull();
    }

    @Test
    @Sql(executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD, scripts = {"classpath:sql/insert_case_pointer.sql"})
    public void testGetCase() throws Exception {
        String caseId = "1644062237356399";
        final String URL = "/cases/" + caseId;

        // Configure WireMock stub for ServicePersistenceAPI getCases endpoint
        final String getCasesResponseBody = """
            [
                {
                    "case_details": {
                        "id": 1644062237356399,
                        "case_type_id": "PCS",
                        "jurisdiction": "PROBATE",
                        "state": "CaseCreated",
                        "version": 1,
                        "security_classification": "PUBLIC",
                        "case_data": {
                            "PersonFirstName": "ccd-Existing",
                            "PersonLastName": "Roof",
                            "PersonAddress": {
                                "Country": "Wales",
                                "Postcode": "WB11DDF",
                                "AddressLine1": "Flat 9",
                                "AddressLine2": "2 Hubble Avenue",
                                "AddressLine3": "ButtonVille"
                            }
                        }
                    },
                    "revision": 1
                }
            ]
            """;

        stubFor(WireMock.get(urlMatching("/ccd-persistence/cases.*"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(getCasesResponseBody)));

        final MvcResult mvcResult = mockMvc.perform(get(URL)
            .header(EXPERIMENTAL_HEADER, "experimental")
            .header(REQUEST_ID, "12335")
            .contentType(JSON_CONTENT_TYPE)
        ).andReturn();

        assertThat(mvcResult.getResponse().getStatus()).as(mvcResult.getResponse().getContentAsString()).isEqualTo(200);
        String content = mvcResult.getResponse().getContentAsString();
        assertThat(content).as("Content Should not be null").isNotNull();
        Map<?, ?> responseBody = mapper.readValue(content, Map.class);
        Map<?, ?> responseData = (Map<?, ?>) responseBody.get("data");
        assertThat(responseData.get("PersonLastName")).isEqualTo("Roof");

    }

    @Test
    public void shouldRollbackCasePointerWhenServicePersistenceAPIReturnsErrorsResponse() throws Exception {
        // GIVEN: We first create a case pointer directly by setting up a successful response
        // then simulating a failure on the second request
        final var url = String.format("/caseworkers/%s/jurisdictions/%s/case-types/%s/cases",
            USER_ID, JURISDICTION_ID, DECENTRALISED_CASE_TYPE_ID);

        final var caseDetailsToSave = newCaseDataContent().build();
        caseDetailsToSave.setEvent(anEvent().withEventId(CREATE_CASE_EVENT_ID).build());
        caseDetailsToSave.setData(JacksonUtils.convertValue(data));
        caseDetailsToSave.setToken(generateEventTokenNewCase(USER_ID, JURISDICTION_ID,
            DECENTRALISED_CASE_TYPE_ID, CREATE_CASE_EVENT_ID));

        // WHEN: We stub the ServicePersistenceAPI to return a response with validation errors
        final String errorResponseBody = """
            {
                "errors": ["Field is required", "Invalid value provided"],
                "warnings": [],
                "case_details": null
            }
            """;

        stubFor(WireMock.post(urlEqualTo(SERVICE_PERSISTENCE_API_PATH))
            .withHeader("Idempotency-Key", matching(".*"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(errorResponseBody)));

        // AND: We attempt to create a case via CCD's API
        final var mvcResult = mockMvc.perform(post(url)
            .contentType(JSON_CONTENT_TYPE)
            .content(mapper.writeValueAsBytes(caseDetailsToSave))
        ).andReturn();

        // THEN: The request should fail due to validation errors
        assertThat(mvcResult.getResponse().getStatus())
            .as("Expected 422 Unprocessable Entity due to validation errors")
            .isEqualTo(422);

        // AND: No case pointer should remain in the local database (rolled back)
        final var casePointers = jdbcTemplate.query("SELECT * FROM case_data", this::mapCaseData);
        assertThat(casePointers).as("Expected no case pointers in local database after rollback").isEmpty();
    }

    @Test
    public void shouldReturn409ConflictWhenServicePersistenceAPIReturnsConflict() throws Exception {
        // GIVEN: A decentralised case type with a configured service URL
        final var url = String.format("/caseworkers/%s/jurisdictions/%s/case-types/%s/cases",
            USER_ID, JURISDICTION_ID, DECENTRALISED_CASE_TYPE_ID);

        final var caseDetailsToSave = newCaseDataContent().build();
        caseDetailsToSave.setEvent(anEvent().withEventId(CREATE_CASE_EVENT_ID).build());
        caseDetailsToSave.setData(JacksonUtils.convertValue(data));
        caseDetailsToSave.setToken(generateEventTokenNewCase(USER_ID, JURISDICTION_ID,
            DECENTRALISED_CASE_TYPE_ID, CREATE_CASE_EVENT_ID));

        // WHEN: We stub the ServicePersistenceAPI to return a 409 Conflict response
        stubFor(WireMock.post(urlEqualTo(SERVICE_PERSISTENCE_API_PATH))
            .withHeader("Idempotency-Key", matching(".*"))
            .willReturn(aResponse()
                .withStatus(409)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"message\": \"Case already exists\"}")));

        // AND: We attempt to create a case via CCD's API
        final var mvcResult = mockMvc.perform(post(url)
            .contentType(JSON_CONTENT_TYPE)
            .content(mapper.writeValueAsBytes(caseDetailsToSave))
        ).andReturn();

        // THEN: The request should return a 409 Conflict status
        assertThat(mvcResult.getResponse().getStatus()).as("Expected 409 Conflict response").isEqualTo(409);
    }

    @Test
    @Sql(executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD, scripts = {"classpath:sql/insert_case_pointer.sql"})
    public void shouldSubmitDecentralisedEventAndUpdatePointerMetadata() throws Exception {
        final String caseId = "1644062237356399";
        final Long caseReference = Long.valueOf(caseId);
        final String url = String.format("/caseworkers/%s/jurisdictions/%s/case-types/%s/cases/%s/events",
            USER_ID, JURISDICTION_ID, DECENTRALISED_CASE_TYPE_ID, caseId);

        final Integer initialVersion = jdbcTemplate.queryForObject(
            "SELECT version FROM case_data WHERE reference = ?",
            Integer.class,
            caseReference
        );
        assertThat(initialVersion).as("Case pointer should exist before submitting event").isNotNull();

        final JsonNode existingCaseData = buildLegacyPersonData();

        wireMockServer.stubFor(WireMock.get(urlPathEqualTo("/ccd-persistence/cases"))
            .withQueryParam("case-refs", equalTo(caseId))
            .willReturn(okJson(mapper.writeValueAsString(
                List.of(remoteCaseDetails(caseReference, existingCaseData, 1, "CaseCreated"))))));

        final JsonNode updatedCaseData = existingCaseData.deepCopy();

        final int expectedRevision = 2;
        final var submitResponse = mapper.createObjectNode();
        submitResponse.putArray("errors");
        submitResponse.putArray("warnings");
        final var responseCaseDetails = submitResponse.putObject("case_details");
        responseCaseDetails.put("id", caseReference);
        responseCaseDetails.put("case_type_id", DECENTRALISED_CASE_TYPE_ID);
        responseCaseDetails.put("jurisdiction", JURISDICTION_ID);
        responseCaseDetails.put("state", "CaseUpdated");
        responseCaseDetails.put("version", expectedRevision);
        responseCaseDetails.put("security_classification", "PUBLIC");
        responseCaseDetails.set("case_data", updatedCaseData);
        submitResponse.put("revision", expectedRevision);

        wireMockServer.stubFor(WireMock.post(urlEqualTo(SERVICE_PERSISTENCE_API_PATH))
            .withHeader("Idempotency-Key", matching(".*"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(mapper.writeValueAsString(submitResponse))));

        stubSuccessfulBeforeStartCallback();

        final String eventToken = startEventToken(caseId, "UPDATE-EVENT");
        final var caseDetailsContent = buildEventContent(eventToken, updatedCaseData, "UPDATE-EVENT");
        final var mvcResult = submitEvent(url, caseDetailsContent);

        assertThat(mvcResult.getResponse().getStatus())
            .as("Expected successful decentralised event submission")
            .isEqualTo(201);
        final JsonNode responseJson = mapper.readTree(mvcResult.getResponse().getContentAsString());
        final JsonNode caseDataNode = responseJson.get(CASE_DATA_FIELD);
        assertThat(caseDataNode.get("PersonLastName")).isEqualTo(updatedCaseData.get("PersonLastName"));
        assertThat(caseDataNode.get("PersonAddress")).isEqualTo(updatedCaseData.get("PersonAddress"));

        verify(getRequestedFor(urlPathEqualTo("/ccd-persistence/cases"))
            .withQueryParam("case-refs", equalTo(caseId)));
        verify(postRequestedFor(urlEqualTo(SERVICE_PERSISTENCE_API_PATH))
            .withHeader("Idempotency-Key", matching(".*")));

        final Integer updatedVersion = jdbcTemplate.queryForObject(
            "SELECT version FROM case_data WHERE reference = ?",
            Integer.class,
            caseReference
        );
        assertThat(updatedVersion)
            .as("Pointer version should be updated to the newest decentralised revision")
            .isEqualTo(expectedRevision);


        final String storedData = jdbcTemplate.queryForObject(
            "SELECT data::TEXT FROM case_data WHERE reference = ?",
            String.class,
            caseReference
        );
        assertThat(storedData).as("Decentralised pointer should not store mutable case data").isEqualTo("{}");

    }

    @Test
    @Sql(executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD, scripts = {"classpath:sql/insert_case_pointer.sql"})
    public void shouldReturnDecentralisedEventsForCaseworker() throws Exception {
        final String caseReference = "1644062237356399";
        final String url = String.format("/caseworkers/%s/jurisdictions/%s/case-types/%s/cases/%s/events",
            USER_ID, JURISDICTION_ID, DECENTRALISED_CASE_TYPE_ID, caseReference);

        stubRoleAssignments(caseReference);

        final Long caseReferenceId = Long.valueOf(caseReference);
        final JsonNode existingCaseData = buildLegacyPersonData();

        wireMockServer.stubFor(WireMock.get(urlPathEqualTo("/ccd-persistence/cases"))
            .withQueryParam("case-refs", equalTo(caseReference))
            .willReturn(okJson(mapper.writeValueAsString(
                List.of(remoteCaseDetails(caseReferenceId, existingCaseData, 1, "CaseCreated"))))));

        final ArrayNode historyPayload = mapper.createArrayNode();
        historyPayload.add(decentralisedAuditEvent(
            caseReferenceId,
            99L,
            "Create Case",
            "CREATE-CASE",
            "Decentralised case created",
            "Remote service created the case",
            "CaseCreated",
            "CaseCreated",
            "2024-06-15T10:15:30"));

        wireMockServer.stubFor(WireMock.get(urlEqualTo("/ccd-persistence/cases/" + caseReference + "/history"))
            .willReturn(okJson(mapper.writeValueAsString(historyPayload)).withStatus(200)));

        final MvcResult mvcResult = mockMvc.perform(get(url)
            .contentType(JSON_CONTENT_TYPE))
            .andReturn();

        assertThat(mvcResult.getResponse().getStatus())
            .as("Expected decentralised events to be returned")
            .isEqualTo(200);

        final AuditEvent[] events =
            mapper.readValue(mvcResult.getResponse().getContentAsString(), AuditEvent[].class);

        assertThat(events)
            .as("Decentralised events response should surface the remote audit entry")
            .hasSize(1);

        final AuditEvent event = events[0];
        assertThat(event.getEventName()).isEqualTo("Create Case");
        assertThat(event.getEventId()).isEqualTo("CREATE-CASE");
        assertThat(event.getCaseTypeId()).isEqualTo(DECENTRALISED_CASE_TYPE_ID);
        assertThat(event.getStateId()).isEqualTo("CaseCreated");

        verify(getRequestedFor(urlEqualTo("/ccd-persistence/cases/" + caseReference + "/history")));

    }

    @Test
    @Sql(executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD, scripts = {"classpath:sql/insert_case_pointer.sql"})
    public void shouldReturnDecentralisedEventHistoryForCaseworker() throws Exception {
        final String caseReference = "1644062237356399";
        final Long caseReferenceId = Long.valueOf(caseReference);
        final long eventId = 99L;
        final String url = String.format(
            "/aggregated/caseworkers/%s/jurisdictions/%s/case-types/%s/cases/%s/events/%d/case-history",
            USER_ID, JURISDICTION_ID, DECENTRALISED_CASE_TYPE_ID, caseReference, eventId);

        stubRoleAssignments(caseReference);

        final JsonNode existingCaseData = buildLegacyPersonData();

        wireMockServer.stubFor(WireMock.get(urlPathEqualTo("/ccd-persistence/cases"))
            .withQueryParam("case-refs", equalTo(caseReference))
            .willReturn(okJson(mapper.writeValueAsString(
                List.of(remoteCaseDetails(caseReferenceId, existingCaseData, 1, "CaseCreated"))))));

        final ObjectNode eventPayload = decentralisedAuditEvent(
            caseReferenceId,
            eventId,
            "Create Case",
            "CREATE-CASE",
            "Decentralised case created",
            "Remote service created the case",
            "CaseCreated",
            "CaseCreated",
            "2024-06-15T10:45:00");

        wireMockServer.stubFor(WireMock.get(urlEqualTo("/ccd-persistence/cases/" + caseReference + "/history/"
            + eventId))
            .willReturn(okJson(mapper.writeValueAsString(eventPayload)).withStatus(200)));

        final MvcResult mvcResult = mockMvc.perform(get(url)
            .contentType(JSON_CONTENT_TYPE)
            .header(EXPERIMENTAL_HEADER, "experimental"))
            .andReturn();

        final int status = mvcResult.getResponse().getStatus();
        assertThat(status).as("Expected decentralised case history view to be returned").isEqualTo(200);

        final JsonNode response = mapper.readTree(mvcResult.getResponse().getContentAsString());
        assertThat(response.get("case_id").asText())
            .as("Response should include original case reference")
            .isEqualTo(caseReference);

        final JsonNode responseEvent = response.get("event");
        assertThat(responseEvent.get("id").asLong())
            .as("Case history view should include decentralised event id")
            .isEqualTo(eventId);
        assertThat(responseEvent.get("event_name").asText()).isEqualTo("Create Case");
        assertThat(responseEvent.get("event_id").asText()).isEqualTo("CREATE-CASE");
        assertThat(responseEvent.get("state_id").asText()).isEqualTo("CaseCreated");

        verify(getRequestedFor(urlEqualTo("/ccd-persistence/cases/" + caseReference + "/history/" + eventId)));

    }

    @Test
    @Sql(executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD, scripts = {"classpath:sql/insert_case_pointer.sql"})
    public void shouldGetCaseViewWithSingleGetCasesCall() throws Exception {
        final String caseReference = "1644062237356399";
        final Long caseReferenceId = Long.valueOf(caseReference);

        final ObjectNode definition =
            (ObjectNode) mapper.readTree(getTestDefinition(wiremockPort, DECENTRALISED_CASE_TYPE_ID));
        final ArrayNode definitionEvents = (ArrayNode) definition.get("events");
        for (int i = definitionEvents.size() - 1; i >= 0; i--) {
            if ("PRE-STATES-NULL".equals(definitionEvents.get(i).get("id").asText())) {
                definitionEvents.remove(i);
            }
        }
        stubFor(WireMock.get(urlMatching("/api/data/case-type/" + DECENTRALISED_CASE_TYPE_ID))
            .willReturn(okJson(mapper.writeValueAsString(definition))));

        stubRoleAssignments(caseReference);

        wireMockServer.stubFor(WireMock.get(urlPathEqualTo(SERVICE_PERSISTENCE_API_PATH))
            .withQueryParam("case-refs", equalTo(caseReference))
            .willReturn(okJson(mapper.writeValueAsString(
                List.of(remoteCaseDetails(caseReferenceId, buildLegacyPersonData(), 1, "CaseCreated"))))));

        final ArrayNode history = mapper.createArrayNode();
        history.add(decentralisedAuditEvent(caseReferenceId, 2L, "Non Blocking", "UPDATE-EVENT",
            "summary", "description", "CaseCreated", "Case Created", "2024-06-16T10:15:30"));
        history.add(decentralisedAuditEvent(caseReferenceId, 1L, "Create Case", "CREATE-CASE",
            "summary", "description", "CaseCreated", "Case Created", "2024-06-15T10:15:30"));
        wireMockServer.stubFor(WireMock.get(urlEqualTo(SERVICE_PERSISTENCE_API_PATH + "/" + caseReference + "/history"))
            .willReturn(okJson(mapper.writeValueAsString(history))));

        final MvcResult result = mockMvc.perform(get("/internal/cases/" + caseReference)
                .header(EXPERIMENTAL_HEADER, "true")
                .contentType(JSON_CONTENT_TYPE))
            .andReturn();

        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(200);
        final JsonNode body = mapper.readTree(result.getResponse().getContentAsString());
        assertThat(body.get("events").findValuesAsText("event_id")).containsExactly("CREATE-CASE");

        verify(exactly(1), getRequestedFor(urlPathEqualTo(SERVICE_PERSISTENCE_API_PATH))
            .withQueryParam("case-refs", equalTo(caseReference)));
    }

    @Test
    @Sql(executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD, scripts = {"classpath:sql/insert_case_pointer.sql"})
    public void shouldReturn422WhenDecentralisedServiceReturnsErrors() throws Exception {
        final String caseId = "1644062237356399";
        final Long caseReference = Long.valueOf(caseId);
        final String url = String.format("/caseworkers/%s/jurisdictions/%s/case-types/%s/cases/%s/events",
            USER_ID, JURISDICTION_ID, DECENTRALISED_CASE_TYPE_ID, caseId);

        final Integer initialVersion = jdbcTemplate.queryForObject(
            "SELECT version FROM case_data WHERE reference = ?",
            Integer.class,
            caseReference
        );
        assertThat(initialVersion).as("Case pointer should exist before submitting event").isNotNull();

        final JsonNode existingCaseData = buildLegacyPersonData();

        wireMockServer.stubFor(WireMock.get(urlPathEqualTo("/ccd-persistence/cases"))
            .withQueryParam("case-refs", equalTo(caseId))
            .willReturn(okJson(mapper.writeValueAsString(
                List.of(remoteCaseDetails(caseReference, existingCaseData, 1, "CaseCreated"))))));

        wireMockServer.stubFor(WireMock.post(urlEqualTo(SERVICE_PERSISTENCE_API_PATH))
            .withHeader("Idempotency-Key", matching(".*"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": ["Field is required"],
                        "warnings": [],
                        "case_details": null
                    }
                    """)));

        stubSuccessfulBeforeStartCallback();

        final String eventToken = startEventToken(caseId, "UPDATE-EVENT");
        final var caseDetailsContent = buildEventContent(eventToken, existingCaseData, "UPDATE-EVENT");
        final var mvcResult = submitEvent(url, caseDetailsContent);

        assertThat(mvcResult.getResponse().getStatus())
            .as("Expected validation errors from decentralised service")
            .isEqualTo(422);

        verify(getRequestedFor(urlPathEqualTo("/ccd-persistence/cases"))
            .withQueryParam("case-refs", equalTo(caseId)));
        verify(postRequestedFor(urlEqualTo(SERVICE_PERSISTENCE_API_PATH))
            .withHeader("Idempotency-Key", matching(".*")));

        final Integer updatedVersion = jdbcTemplate.queryForObject(
            "SELECT version FROM case_data WHERE reference = ?",
            Integer.class,
            caseReference
        );
        assertThat(updatedVersion)
            .as("Pointer version should remain unchanged when decentralised submit fails")
            .isEqualTo(initialVersion);

        final String storedData = jdbcTemplate.queryForObject(
            "SELECT data::TEXT FROM case_data WHERE reference = ?",
            String.class,
            caseReference
        );
        assertThat(storedData).as("Pointer should remain as metadata-only shell after failure").isEqualTo("{}");

    }

    @Test
    @Sql(executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD, scripts = {"classpath:sql/insert_case_pointer.sql"})
    public void shouldTreatRepeatedSubmitWithSameTokenIdempotently() throws Exception {
        final String caseId = "1644062237356399";
        final Long caseReference = Long.valueOf(caseId);
        final String url = String.format("/caseworkers/%s/jurisdictions/%s/case-types/%s/cases/%s/events",
            USER_ID, JURISDICTION_ID, DECENTRALISED_CASE_TYPE_ID, caseId);

        final JsonNode existingCaseData = buildLegacyPersonData();

        wireMockServer.stubFor(WireMock.get(urlPathEqualTo("/ccd-persistence/cases"))
            .withQueryParam("case-refs", equalTo(caseId))
            .willReturn(okJson(mapper.writeValueAsString(
                List.of(remoteCaseDetails(caseReference, existingCaseData, 1, "CaseCreated"))))));

        final int expectedRevision = 2;
        final String successResponseBody = mapper.writeValueAsString(submitResponseBody(caseReference,
            expectedRevision,
            existingCaseData));

        wireMockServer.stubFor(WireMock.post(urlEqualTo(SERVICE_PERSISTENCE_API_PATH))
            .inScenario("IdempotentDecentralisedSubmit")
            .whenScenarioStateIs(Scenario.STARTED)
            .withHeader("Idempotency-Key", matching(".*"))
            .willReturn(aResponse()
                .withStatus(201)
                .withHeader("Content-Type", "application/json")
                .withBody(successResponseBody))
            .willSetStateTo("RETRY"));

        wireMockServer.stubFor(WireMock.post(urlEqualTo(SERVICE_PERSISTENCE_API_PATH))
            .inScenario("IdempotentDecentralisedSubmit")
            .whenScenarioStateIs("RETRY")
            .withHeader("Idempotency-Key", matching(".*"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(successResponseBody)));

        stubSuccessfulBeforeStartCallback();

        final String eventToken = startEventToken(caseId, "UPDATE-EVENT");
        final var caseDetailsContent = buildEventContent(eventToken, existingCaseData, "UPDATE-EVENT");

        final var firstResult = submitEvent(url, caseDetailsContent);
        assertThat(firstResult.getResponse().getStatus()).as("First submission should create the event").isEqualTo(201);

        final Integer versionAfterFirstSubmit = jdbcTemplate.queryForObject(
            "SELECT version FROM case_data WHERE reference = ?",
            Integer.class,
            caseReference
        );
        assertThat(versionAfterFirstSubmit).isEqualTo(expectedRevision);

        final var secondResult = submitEvent(url, caseDetailsContent);
        assertThat(secondResult.getResponse().getStatus())
            .as("Replay should not trigger a second create in the decentralised service")
            .isIn(200, 201);
        assertThat(secondResult.getResponse().getContentAsString())
            .as("Idempotent response body should match first submission")
            .isEqualTo(firstResult.getResponse().getContentAsString());

        final Integer versionAfterSecondSubmit = jdbcTemplate.queryForObject(
            "SELECT version FROM case_data WHERE reference = ?",
            Integer.class,
            caseReference
        );
        assertThat(versionAfterSecondSubmit).isEqualTo(expectedRevision);
    }

    private void stubRoleAssignments(String caseReference) {
        final String responseJson = roleAssignmentResponseJson(
            userRoleAssignmentJson(USER_ID, MockUtils.ROLE_CASEWORKER_PUBLIC, caseReference,
                DECENTRALISED_CASE_TYPE_ID),
            userRoleAssignmentJson(USER_ID, MockUtils.ROLE_TEST_PUBLIC, caseReference,
                DECENTRALISED_CASE_TYPE_ID));

        stubFor(WireMock.get(urlEqualTo("/am/role-assignments/actors/" + USER_ID))
            .willReturn(okJson(responseJson).withStatus(200)));
    }

    private ObjectNode submitResponseBody(Long caseReference, int revision, JsonNode caseData) {
        final ObjectNode response = mapper.createObjectNode();
        response.putArray("errors");
        response.putArray("warnings");
        final ObjectNode caseDetailsNode = response.putObject("case_details");
        caseDetailsNode.put("id", caseReference);
        caseDetailsNode.put("case_type_id", DECENTRALISED_CASE_TYPE_ID);
        caseDetailsNode.put("jurisdiction", JURISDICTION_ID);
        caseDetailsNode.put("state", "CaseUpdated");
        caseDetailsNode.put("version", revision);
        caseDetailsNode.put("security_classification", "PUBLIC");
        caseDetailsNode.set("case_data", caseData);
        response.put("revision", revision);
        return response;
    }

    private String getTestDefinition(int port, String caseTypeId) {
        return CallbackTestData.getTestDefinition(port)
            .replace("CallbackCase", caseTypeId)
            .replace("\"id\": \"TEST\"", "\"id\": \"" + JURISDICTION_ID + "\"");
    }

    private ObjectNode decentralisedAuditEvent(Long caseReferenceId,
                                               long eventId,
                                               String eventName,
                                               String eventIdentifier,
                                               String summary,
                                               String description,
                                               String stateId,
                                               String stateName,
                                               String createdDate) {
        final ObjectNode eventWrapper = mapper.createObjectNode();
        eventWrapper.put("id", eventId);
        eventWrapper.put("case_reference", caseReferenceId);
        final ObjectNode eventNode = eventWrapper.putObject("event");
        eventNode.put("event_name", eventName);
        eventNode.put("summary", summary);
        eventNode.put("description", description);
        eventNode.put("state_id", stateId);
        eventNode.put("state_name", stateName);
        eventNode.put("case_type_id", DECENTRALISED_CASE_TYPE_ID);
        eventNode.put("created_date", createdDate);
        eventNode.put("security_classification", "PUBLIC");
        eventNode.put("id", eventIdentifier);
        return eventWrapper;
    }

    private Map<String, Object> extractCaseDataFromResponse(MvcResult mvcResult) throws Exception {
        final var responseJson = mapper.readTree(mvcResult.getResponse().getContentAsString());
        JsonNode caseDataNode = responseJson.get(CASE_DATA_FIELD);
        return mapper.convertValue(caseDataNode, Map.class);
    }

    private ObjectNode remoteCaseDetails(Long caseReference,
                                         JsonNode caseData,
                                         int version,
                                         String state) {
        final ObjectNode wrapper = mapper.createObjectNode();
        final ObjectNode remoteCase = wrapper.putObject("case_details");
        remoteCase.put("id", caseReference);
        remoteCase.put("case_type_id", DECENTRALISED_CASE_TYPE_ID);
        remoteCase.put("jurisdiction", JURISDICTION_ID);
        remoteCase.put("state", state);
        remoteCase.put("version", version);
        remoteCase.put("security_classification", "PUBLIC");
        remoteCase.set("case_data", caseData);
        wrapper.put("revision", version);
        return wrapper;
    }

    private String startEventToken(String caseId, String eventId) throws Exception {
        final String startEventUrl = String.format(
            "/caseworkers/%s/jurisdictions/%s/case-types/%s/cases/%s/event-triggers/%s/token",
            USER_ID,
            JURISDICTION_ID,
            DECENTRALISED_CASE_TYPE_ID,
            caseId,
            eventId
        );

        final var startEventResult = mockMvc.perform(get(startEventUrl)
            .contentType(JSON_CONTENT_TYPE)
        ).andReturn();

        assertThat(startEventResult.getResponse().getStatus())
            .as("Start event should provide a valid token")
            .isEqualTo(200);
        final JsonNode startEventJson = mapper.readTree(startEventResult.getResponse().getContentAsString());
        return startEventJson.get("token").asText();
    }

    private CaseDataContent buildEventContent(String token, JsonNode caseData, String eventId) {
        final var content = newCaseDataContent().build();
        content.setToken(token);
        content.setEvent(anEvent().withEventId(eventId).build());
        content.setData(JacksonUtils.convertValue(caseData));
        return content;
    }

    private MvcResult submitEvent(String url, CaseDataContent content) throws Exception {
        return mockMvc.perform(post(url)
            .contentType(JSON_CONTENT_TYPE)
            .content(mapper.writeValueAsBytes(content))
        ).andReturn();
    }

    private void stubSuccessfulBeforeStartCallback() {
        wireMockServer.stubFor(WireMock.post(urlMatching("/before-start.*"))
            .willReturn(okJson("""
                {
                  "data": {},
                  "errors": [],
                  "warnings": []
                }
                """).withStatus(200)));
    }

    private JsonNode buildLegacyPersonData() {
        final ObjectNode person = mapper.createObjectNode();
        final ObjectNode address = mapper.createObjectNode();
        address.put("Country", "Wales");
        address.put("Postcode", "WB11DDF");
        address.put("AddressLine1", "Flat 9");
        address.put("AddressLine2", "2 Hubble Avenue");
        address.put("AddressLine3", "ButtonVille");
        person.set("PersonAddress", address);
        person.put("PersonLastName", "Roof");
        person.put("PersonFirstName", "ccd-Existing");
        return person;
    }
}
