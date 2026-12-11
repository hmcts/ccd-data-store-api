package uk.gov.hmcts.ccd.datastore.befta;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DateCaseClosedCleanupContextTest {

    private static final long CASE_REFERENCE = 1234567890123456L;

    @AfterEach
    void clearContext() {
        DateCaseClosedCleanupContext.clear();
    }

    @Test
    void recordsUniqueReferencesForScenarioTeardown() {
        DateCaseClosedCleanupContext.beginScenario();

        DateCaseClosedCleanupContext.registerCaseReference(Long.toString(CASE_REFERENCE));
        DateCaseClosedCleanupContext.registerCaseReference(CASE_REFERENCE);

        assertThat(DateCaseClosedCleanupContext.currentScenario().getCaseReferences())
            .isEqualTo(List.of(CASE_REFERENCE));
    }

    @Test
    void rejectsRegistrationWhenThereIsNoActiveScenario() {
        assertThatThrownBy(() -> DateCaseClosedCleanupContext.registerCaseReference(CASE_REFERENCE))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void removesScenarioStateWhenItIsCleared() {
        DateCaseClosedCleanupContext.beginScenario();
        DateCaseClosedCleanupContext.registerCaseReference(CASE_REFERENCE);

        DateCaseClosedCleanupContext.clear();

        assertThat(DateCaseClosedCleanupContext.currentScenario()).isNull();
    }
}
