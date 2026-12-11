package uk.gov.hmcts.ccd.datastore.befta;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DateCaseClosedCleanupContextTest {

    @AfterEach
    void clearContext() {
        DateCaseClosedCleanupContext.clear();
    }

    @Test
    void recordsUniqueReferencesForScenarioTeardown() {
        DateCaseClosedCleanupContext.beginScenario();

        DateCaseClosedCleanupContext.registerCaseReference("1234567890123456");
        DateCaseClosedCleanupContext.registerCaseReference(1234567890123456L);

        assertThat(DateCaseClosedCleanupContext.currentScenario().getCaseReferences())
            .isEqualTo(List.of(1234567890123456L));
    }

    @Test
    void rejectsRegistrationWhenThereIsNoActiveScenario() {
        assertThatThrownBy(() -> DateCaseClosedCleanupContext.registerCaseReference(1234567890123456L))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void removesScenarioStateWhenItIsCleared() {
        DateCaseClosedCleanupContext.beginScenario();
        DateCaseClosedCleanupContext.registerCaseReference(1234567890123456L);

        DateCaseClosedCleanupContext.clear();

        assertThat(DateCaseClosedCleanupContext.currentScenario()).isNull();
    }
}
