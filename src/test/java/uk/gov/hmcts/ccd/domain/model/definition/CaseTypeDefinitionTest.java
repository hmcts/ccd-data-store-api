package uk.gov.hmcts.ccd.domain.model.definition;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.hmcts.ccd.TestFixtures.fromFileAsString;
import static uk.gov.hmcts.ccd.domain.service.common.TestBuildersUtil.CaseFieldBuilder.newCaseField;
import static uk.gov.hmcts.ccd.domain.service.common.TestBuildersUtil.FieldTypeBuilder.aFieldType;

class CaseTypeDefinitionTest {

    private static final String TEXT_TYPE = "Text";
    private static final String NAME = "Name";
    private static final String SURNAME = "Surname";

    private final uk.gov.hmcts.ccd.domain.model.definition.CaseFieldDefinition name =
            newCaseField().withId(NAME).withFieldType(aFieldType().withId(TEXT_TYPE).withType(TEXT_TYPE).build())
                    .build();
    private final uk.gov.hmcts.ccd.domain.model.definition.CaseFieldDefinition surname =
            newCaseField().withId(SURNAME).withFieldType(aFieldType().withId(TEXT_TYPE).withType(TEXT_TYPE).build())
                    .build();

    private uk.gov.hmcts.ccd.domain.model.definition.CaseTypeDefinition caseTypeDefinition;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper()
            .registerModule(new Jdk8Module())
            .registerModule(new ParameterNamesModule(JsonCreator.Mode.PROPERTIES))
            .registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    }

    @Test
    public void ftMasterCaseTypeHashStringComparison() throws JsonProcessingException {
        String fileContent = fromFileAsString("tests/FT-MasterCaseType-payload.json");

        CaseTypeDefinition caseTypeDefinition = objectMapper.readValue(fileContent, CaseTypeDefinition.class);
        CaseTypeDefinition copiedCaseTypeDefinition = caseTypeDefinition.createCopy();

        assertThat(caseTypeDefinition.hashCode()).isNotEqualTo(copiedCaseTypeDefinition.hashCode());

        String originalJson = objectMapper.writeValueAsString(caseTypeDefinition);
        String copiedJson = objectMapper.writeValueAsString(copiedCaseTypeDefinition);

        String originalJsonHash256 = DigestUtils.sha256Hex(originalJson);
        String copiedJsonHash256 = DigestUtils.sha256Hex(copiedJson);

        assertThat(originalJsonHash256).isEqualTo(copiedJsonHash256);
    }

    @Test
    public void displayContextParameterRoundTripsForEventComplexDefinition() throws JsonProcessingException {
        String displayContextParameter = "#ARGUMENT(CATEGORY-LEGAL-OPS,CATEGORY-ADMIN,REGION-1235)";
        String json = """
            {
              "reference": "staffUser",
              "order": 1,
              "display_context_parameter": "#ARGUMENT(CATEGORY-LEGAL-OPS,CATEGORY-ADMIN,REGION-1235)"
            }
            """;

        CaseEventFieldComplexDefinition definition = objectMapper.readValue(json,
            CaseEventFieldComplexDefinition.class);
        CaseEventFieldComplexDefinition copy = definition.createCopy();
        String serialized = objectMapper.writeValueAsString(copy);

        assertThat(displayContextParameter).isEqualTo(definition.getDisplayContextParameter());
        assertThat(displayContextParameter).isEqualTo(copy.getDisplayContextParameter());
        assertThat(displayContextParameter).isEqualTo(objectMapper.readTree(serialized)
            .path("display_context_parameter").asText());
    }

    @Test
    public void beftaCaseType31HashStringComparison() throws JsonProcessingException {
        String fileContent = fromFileAsString("tests/BEFTA-CASETYPE-3-1-payload.json");

        CaseTypeDefinition caseTypeDefinition = objectMapper.readValue(fileContent, CaseTypeDefinition.class);
        CaseTypeDefinition copiedCaseTypeDefinition = caseTypeDefinition.createCopy();

        assertThat(caseTypeDefinition.hashCode()).isNotEqualTo(copiedCaseTypeDefinition.hashCode());

        String originalJson = objectMapper.writeValueAsString(caseTypeDefinition);
        String copiedJson = objectMapper.writeValueAsString(copiedCaseTypeDefinition);

        String originalJsonHash256 = DigestUtils.sha256Hex(originalJson);
        String copiedJsonHash256 = DigestUtils.sha256Hex(copiedJson);

        assertThat(originalJsonHash256).isEqualTo(copiedJsonHash256);
    }

    @Test
    public void ftComplexCrudHashStringComparison() throws JsonProcessingException {
        String fileContent = fromFileAsString("tests/FT-ComplexCRUD-payload.json");

        CaseTypeDefinition caseTypeDefinition = objectMapper.readValue(fileContent, CaseTypeDefinition.class);
        CaseTypeDefinition copiedCaseTypeDefinition = caseTypeDefinition.createCopy();

        assertThat(caseTypeDefinition.hashCode()).isNotEqualTo(copiedCaseTypeDefinition.hashCode());

        String originalJson = objectMapper.writeValueAsString(caseTypeDefinition);
        String copiedJson = objectMapper.writeValueAsString(copiedCaseTypeDefinition);

        String originalJsonHash256 = DigestUtils.sha256Hex(originalJson);
        String copiedJsonHash256 = DigestUtils.sha256Hex(copiedJson);

        assertThat(originalJsonHash256).isEqualTo(copiedJsonHash256);
    }

    @Nested
    @DisplayName("CaseField tests")
    class FindNestedElementsTest {

        @BeforeEach
        void setUp() {
            caseTypeDefinition = new uk.gov.hmcts.ccd.domain.model.definition.CaseTypeDefinition();
            caseTypeDefinition.setCaseFieldDefinitions(Arrays.asList(name, surname));
        }

        @Test
        @DisplayName("returns caseField optional for a valid caseFieldId")
        void getCaseFieldReturnsCaseFieldOptionalForValidCaseFieldId() {
            Optional<uk.gov.hmcts.ccd.domain.model.definition.CaseFieldDefinition> caseFieldOptional =
                    caseTypeDefinition.getCaseField(surname.getId());

            assertThat(caseFieldOptional.isPresent()).isTrue();
            assertThat(surname).isEqualTo(caseFieldOptional.get());
        }

        @Test
        @DisplayName("returns empty optional when caseFieldId is invalid")
        void getCaseFieldReturnsEmptyOptionalWhenCaseFieldIdIsInvalid() {
            Optional<uk.gov.hmcts.ccd.domain.model.definition.CaseFieldDefinition> caseFieldOptional =
                    caseTypeDefinition.getCaseField("invalidId");

            assertThat(caseFieldOptional).isEmpty();
        }
    }
}
}
