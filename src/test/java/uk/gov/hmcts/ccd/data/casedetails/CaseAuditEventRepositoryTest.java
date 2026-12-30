package uk.gov.hmcts.ccd.data.casedetails;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import uk.gov.hmcts.ccd.data.SignificantItemEntity;
import uk.gov.hmcts.ccd.domain.model.definition.CaseDetails;
import uk.gov.hmcts.ccd.domain.model.std.AuditEvent;
import uk.gov.hmcts.ccd.endpoint.exceptions.ResourceNotFoundException;

import jakarta.inject.Inject;
import javax.sql.DataSource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DataJpaTest(properties = "spring.data.jpa.repositories.enabled=false")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@TestPropertySource(locations = "classpath:test.properties")
@ContextConfiguration(classes = {CaseAuditEventRepository.class, CaseAuditEventMapper.class,
    CaseAuditEventRepositoryTest.PersistenceConfiguration.class})
public class CaseAuditEventRepositoryTest {

    @Autowired
    CaseAuditEventRepository classUnderTest;

    @Inject
    protected DataSource db;

    private static final Long CASE_DATA_ID = 69L;

    @TestConfiguration(proxyBeanMethods = false)
    @EntityScan(basePackageClasses = SignificantItemEntity.class)
    static class PersistenceConfiguration {
    }

    @Test
    @DisplayName("should return the earliest event as the 'create event'")
    public void databaseContainsThreeEventsForCaseDetails_getCreateEventCalled_EarliestEventReturned() {

        setUpCaseData(CASE_DATA_ID);

        String createEventSummary = "The Create Event";

        setUpCaseEvent(CASE_DATA_ID, createEventSummary, "2017-09-28 08:46:16.258");
        setUpCaseEvent(CASE_DATA_ID, "First Event after Create Event", "2017-09-28 08:46:16.259");
        setUpCaseEvent(CASE_DATA_ID, "Second Event after Create Event", "2017-09-28 08:46:16.260");

        CaseDetails caseDetails = new CaseDetails();
        caseDetails.setId(String.valueOf(CASE_DATA_ID));

        Optional<AuditEvent> createEventOptional = classUnderTest.getCreateEvent(caseDetails);

        assertTrue(createEventOptional.isPresent());
        assertEquals(createEventSummary, createEventOptional.get().getSummary());
    }

    @Test
    @DisplayName("should return an empty optional if no events for CaseDetails")
    public void databaseContainsNoEventsForCaseDetails_getCreateEventCalled_EmptyOptionalReturned() {

        CaseDetails caseDetails = new CaseDetails();
        caseDetails.setId(String.valueOf(CASE_DATA_ID));

        assertFalse(classUnderTest.getCreateEvent(caseDetails).isPresent());
    }

    @Test
    @DisplayName("should return audit event for the event id")
    public void shouldReturnAuditEventForEventId() {
        String createEventSummary = "The Create Event";

        setUpCaseData(100L);
        Long eventId = setUpCaseEvent(100L, "The Create Event", "2017-09-28 08:46:16.258");

        Optional<AuditEvent> createEventOptional = classUnderTest.findByEventId(eventId);

        assertTrue(createEventOptional.isPresent());
        assertEquals(createEventSummary, createEventOptional.get().getSummary());
    }

    @Test
    @DisplayName("should throw exception when audit event is not found")
    public void shouldThrowExceptionWhenAuditEventNotFound() {
        assertThrows(ResourceNotFoundException.class, () -> classUnderTest.findByEventId(10000L));
    }

    @Test
    @DisplayName("should return the case events without data and dataClassification")
    public void shouldReturnAuditEventListWithoutDataAndDataClassification() {
        setUpCaseData(CASE_DATA_ID);

        setUpCaseEvent(CASE_DATA_ID, "The Create Event", "2017-09-28 08:46:16.258");
        setUpCaseEvent(CASE_DATA_ID, "First Event after Create Event", "2017-09-28 08:46:16.259");
        setUpCaseEvent(CASE_DATA_ID, "Second Event after Create Event", "2017-09-28 08:46:16.260");

        CaseDetails caseDetails = new CaseDetails();
        caseDetails.setId(String.valueOf(CASE_DATA_ID));

        List<AuditEvent> eventList = classUnderTest.findByCase(caseDetails);

        assertAll(
            () -> assertEquals(3, eventList.size()),
            () -> assertNull(eventList.get(0).getData()),
            () -> assertNull(eventList.get(0).getDataClassification()),
            () -> assertNull(eventList.get(1).getData()),
            () -> assertNull(eventList.get(1).getDataClassification()),
            () -> assertNull(eventList.get(2).getData()),
            () -> assertNull(eventList.get(2).getDataClassification())
        );
    }

    private void setUpCaseData(Long caseDataId) {
        new JdbcTemplate(db).update(
            String.format(
                "INSERT INTO CASE_DATA "
                    + "(ID, CASE_TYPE_ID, JURISDICTION, STATE, DATA, REFERENCE, SECURITY_CLASSIFICATION) "
                + "VALUES "
                    + "(%s, 'CASE_TYPE_ID', 'JURISDICTION', 'STATE', '{}', '6969', 'PUBLIC')",
                caseDataId
            )
        );
    }

    private Long setUpCaseEvent(Long caseDataId, String summary, String timestamp) {
        Map<String, Object> params = new HashMap<>();
        params.put("EVENT_ID", "EVENT_ID");
        params.put("CREATED_DATE", timestamp);
        params.put("EVENT_NAME", "EVENT_NAME");
        params.put("SUMMARY", summary);
        params.put("USER_ID", 696969);
        params.put("USER_FIRST_NAME", "USER_FIRST_NAME");
        params.put("USER_LAST_NAME", "USER_LAST_NAME");
        params.put("CASE_DATA_ID", caseDataId);
        params.put("CASE_TYPE_ID", "CASE_TYPE_ID");
        params.put("CASE_TYPE_VERSION", "1");
        params.put("STATE_ID", "STATE_ID");
        params.put("STATE_NAME", "STATE_NAME");
        params.put("DATA", "{}");
        params.put("SECURITY_CLASSIFICATION", "PUBLIC");

        return new SimpleJdbcInsert(db)
            .withTableName("CASE_EVENT")
            .usingGeneratedKeyColumns("id")
            .executeAndReturnKey(params).longValue();
    }

}
