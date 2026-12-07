package uk.gov.hmcts.ccd.v2.external.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.Transaction;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.BasicTypeReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import uk.gov.hmcts.ccd.data.caseclosed.DateCaseClosedEntity;
import uk.gov.hmcts.ccd.data.caseclosed.DateCaseClosedRepository;
import uk.gov.hmcts.ccd.data.caselinking.CaseLinkRepository;
import uk.gov.hmcts.ccd.data.user.UserRepository;
import uk.gov.hmcts.ccd.domain.model.caselinking.CaseLink;
import uk.gov.hmcts.ccd.domain.model.caselinking.CaseLinksResource;
import uk.gov.hmcts.ccd.domain.model.definition.CaseDetails;
import uk.gov.hmcts.ccd.domain.service.caselinking.CaseLinkService;
import uk.gov.hmcts.ccd.domain.service.getcase.GetCaseOperation;
import uk.gov.hmcts.ccd.endpoint.exceptions.ForbiddenException;

@ExtendWith(MockitoExtension.class)
class TestingSupportControllerTest {
    private static final String BEFTA_MASTER_ROLE = "caseworker-befta_master";

    @Mock
    private SessionFactory sessionFactory;
    @Mock
    private Session session;
    @Mock
    private NativeQuery nativeQuery;
    @Mock
    private Transaction transaction;

    @Mock
    private CaseLinkService caseLinkService;
    @Mock
    private DateCaseClosedRepository dateCaseClosedRepository;
    @Mock
    private GetCaseOperation getCaseOperation;
    @Mock
    private UserRepository userRepository;
    @Mock
    private CaseLinkRepository caseLinkRepository;

    @InjectMocks
    private TestingSupportController testingSupportController;

    @Test
    void getCaseLink_shouldCallFindCaseLinks() {

        // GIVEN
        String caseReference = "4444333322221111";
        List<CaseLink> expectedCaseLinks = List.of(new CaseLink());
        doReturn(expectedCaseLinks).when(caseLinkService).findCaseLinks(caseReference);

        // WHEN
        ResponseEntity<CaseLinksResource> actualResponse = testingSupportController.getCaseLink(caseReference);

        // THEN
        assertEquals(expectedCaseLinks, Objects.requireNonNull(actualResponse.getBody()).getCaseLinks());
        verify(caseLinkService, times(1)).findCaseLinks(caseReference);
    }

    @Test
    void shouldDeleteOutgoingCaseLinksAndReturnInternalCaseDataId() {
        final String caseReference = "4444333322221111";
        CaseDetails caseDetails = new CaseDetails();
        caseDetails.setId("123");
        caseDetails.setJurisdiction("BEFTA_MASTER");
        caseDetails.setCaseTypeId("FT_CaseLinkMigration");
        when(userRepository.anyRoleEqualsTo(BEFTA_MASTER_ROLE)).thenReturn(true);
        when(getCaseOperation.execute(caseReference)).thenReturn(Optional.of(caseDetails));
        when(caseLinkRepository.deleteAllByCaseReference(Long.valueOf(caseReference))).thenReturn(2);

        ResponseEntity<Map<String, Long>> response = testingSupportController.deleteCaseLinks(caseReference);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(Map.of("caseDataId", 123L, "deletedLinks", 2L), response.getBody());
        verify(getCaseOperation).execute(caseReference);
        verify(caseLinkRepository).deleteAllByCaseReference(Long.valueOf(caseReference));
        verifyNoMoreInteractions(getCaseOperation, caseLinkRepository);
        verifyNoInteractions(caseLinkService);
    }

    @Test
    void shouldNotDeleteCaseLinksWhenCaseIsUnavailableToCaller() {
        String caseReference = "4444333322221111";
        when(userRepository.anyRoleEqualsTo(BEFTA_MASTER_ROLE)).thenReturn(true);
        when(getCaseOperation.execute(caseReference)).thenReturn(Optional.empty());

        ResponseEntity<Map<String, Long>> response = testingSupportController.deleteCaseLinks(caseReference);

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertThat(response.getBody()).isNull();
        verifyNoInteractions(caseLinkRepository);
    }

    @Test
    void shouldRequireBeftaRoleBeforeLookingUpCase() {
        when(userRepository.anyRoleEqualsTo(BEFTA_MASTER_ROLE)).thenReturn(false);

        assertThrows(ForbiddenException.class, () -> testingSupportController.deleteCaseLinks("4444333322221111"));

        verifyNoInteractions(getCaseOperation, caseLinkRepository);
    }

    @ParameterizedTest
    @CsvSource({"BEFTA_MASTER, FT_MasterCaseType", "OTHER_JURISDICTION, FT_CaseLinkMigration"})
    void shouldNotDeleteLinksForCasesOutsideMigrationFixture(String jurisdiction, String caseType) {
        final String caseReference = "4444333322221111";
        CaseDetails caseDetails = new CaseDetails();
        caseDetails.setJurisdiction(jurisdiction);
        caseDetails.setCaseTypeId(caseType);
        when(userRepository.anyRoleEqualsTo(BEFTA_MASTER_ROLE)).thenReturn(true);
        when(getCaseOperation.execute(caseReference)).thenReturn(Optional.of(caseDetails));

        assertEquals(HttpStatus.NOT_FOUND, testingSupportController.deleteCaseLinks(caseReference).getStatusCode());

        verifyNoInteractions(caseLinkRepository);
    }

    @Test
    void shouldDeleteCaseTypeIds() {
        when(sessionFactory.openSession())
            .thenReturn(session);
        when(session.createNativeQuery(anyString()))
            .thenReturn(nativeQuery);
        when(nativeQuery.setParameterList(eq("caseTypeReferences"), anyList(), any(BasicTypeReference.class)))
            .thenReturn(nativeQuery);
        when(session.getTransaction())
            .thenReturn(transaction);
        testingSupportController.dataCaseTypeIdDelete(BigInteger.ONE, "Benefit");
        verify(session, times(4))
            .createNativeQuery(anyString());
    }

    @Test
    void shouldCreateDateCaseClosedRecord() {
        final LocalDateTime stateChangeDate = LocalDateTime.of(2025, 5, 8, 12, 30);
        TestingSupportController.DateCaseClosedRequest request =
            new TestingSupportController.DateCaseClosedRequest();
        request.setCcdCaseNumber(1234567890123456L);
        request.setState("Closed");
        request.setStateCategory("Closed");
        request.setStateChangeDate(stateChangeDate);
        when(dateCaseClosedRepository.save(any(DateCaseClosedEntity.class))).thenAnswer(invocation -> {
            DateCaseClosedEntity entity = invocation.getArgument(0);
            entity.setId(1L);
            return entity;
        });

        ResponseEntity<DateCaseClosedEntity> response = testingSupportController.dateCaseClosedPost(request);

        DateCaseClosedEntity responseBody = Objects.requireNonNull(response.getBody());
        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals(1234567890123456L, responseBody.getCcdCaseNumber());
        assertEquals("Closed", responseBody.getState());
        assertEquals("Closed", responseBody.getStateCategory());
        assertEquals(stateChangeDate, responseBody.getStateChangeDate());
    }

    @Test
    void shouldDeleteExistingDateCaseClosedRecords() {
        when(sessionFactory.openSession())
            .thenReturn(session);
        when(session.createNativeQuery(anyString()))
            .thenReturn(nativeQuery);
        when(nativeQuery.setParameter(anyString(), any()))
            .thenReturn(nativeQuery);
        when(session.getTransaction())
            .thenReturn(transaction);

        ResponseEntity<Void> response = testingSupportController.dateCaseClosedDelete(LocalDate.of(2025, 1, 1));

        assertEquals(HttpStatus.NO_CONTENT, response.getStatusCode());
        verify(session).createNativeQuery(
            "DELETE FROM date_case_closed "
                + "WHERE state_change_date < :stateChangeDateEnd"
        );
        verify(nativeQuery).setParameter("stateChangeDateEnd", Timestamp.valueOf("2025-01-02 00:00:00"));
    }
}
