package uk.gov.hmcts.ccd.v2.external.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static uk.gov.hmcts.ccd.domain.service.common.AccessControlService.CAN_UPDATE;
import static uk.gov.hmcts.ccd.domain.service.common.TestBuildersUtil.AccessControlListBuilder.anAcl;
import static uk.gov.hmcts.ccd.domain.service.common.TestBuildersUtil.CaseStateBuilder.newState;
import static uk.gov.hmcts.ccd.domain.service.common.TestBuildersUtil.CaseTypeBuilder.newCaseType;

import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.Transaction;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.BasicTypeReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import uk.gov.hmcts.ccd.ApplicationParams;
import uk.gov.hmcts.ccd.auditlog.AuditOperationType;
import uk.gov.hmcts.ccd.auditlog.aop.AuditAspect;
import uk.gov.hmcts.ccd.auditlog.aop.AuditContext;
import uk.gov.hmcts.ccd.auditlog.aop.AuditContextHolder;
import uk.gov.hmcts.ccd.data.caseclosed.DateCaseClosedEntity;
import uk.gov.hmcts.ccd.data.caseclosed.DateCaseClosedRepository;
import uk.gov.hmcts.ccd.data.caselinking.CaseLinkRepository;
import uk.gov.hmcts.ccd.data.definition.CaseDefinitionRepository;
import uk.gov.hmcts.ccd.data.user.UserRepository;
import uk.gov.hmcts.ccd.domain.model.casedataaccesscontrol.AccessProfile;
import uk.gov.hmcts.ccd.domain.model.caselinking.CaseLink;
import uk.gov.hmcts.ccd.domain.model.caselinking.CaseLinksResource;
import uk.gov.hmcts.ccd.domain.model.definition.CaseDetails;
import uk.gov.hmcts.ccd.domain.model.definition.CaseTypeDefinition;
import uk.gov.hmcts.ccd.domain.service.caselinking.CaseLinkService;
import uk.gov.hmcts.ccd.domain.service.common.AttributeBasedAccessControlService;
import uk.gov.hmcts.ccd.domain.service.common.CaseAccessService;
import uk.gov.hmcts.ccd.domain.service.common.CompoundAccessControlService;
import uk.gov.hmcts.ccd.domain.service.getcase.GetCaseOperation;
import uk.gov.hmcts.ccd.endpoint.exceptions.ForbiddenException;

@ExtendWith(MockitoExtension.class)
class TestingSupportControllerTest {
    private static final String BEFTA_MASTER_ROLE = "caseworker-befta_master";
    private static final String MIGRATION_CASE_REFERENCE = "4444333322221111";
    private static final String MIGRATION_CASE_TYPE = "FT_CaseLinkMigration";
    private static final String CASE_CREATED = "CaseCreated";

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
    @Mock
    private CaseDefinitionRepository caseDefinitionRepository;
    @Mock
    private CaseAccessService caseAccessService;
    @Spy
    private AttributeBasedAccessControlService accessControlService = new AttributeBasedAccessControlService(
        mock(ApplicationParams.class), mock(CompoundAccessControlService.class));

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
        Set<AccessProfile> profiles = beftaProfiles(false);
        final CaseTypeDefinition definition = givenReadableMigrationCase(profiles, true, true);
        when(caseLinkRepository.deleteAllByCaseReference(Long.valueOf(MIGRATION_CASE_REFERENCE))).thenReturn(2);

        ResponseEntity<Map<String, Long>> response = testingSupportController.deleteCaseLinks(MIGRATION_CASE_REFERENCE);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(Map.of("caseDataId", 123L, "deletedLinks", 2L), response.getBody());
        verify(getCaseOperation).execute(MIGRATION_CASE_REFERENCE);
        verify(accessControlService).canAccessCaseTypeWithCriteria(definition, profiles, CAN_UPDATE);
        verify(accessControlService).canAccessCaseStateWithCriteria(CASE_CREATED, definition, profiles, CAN_UPDATE);
        verify(caseLinkRepository).deleteAllByCaseReference(Long.valueOf(MIGRATION_CASE_REFERENCE));
        verifyNoMoreInteractions(getCaseOperation, caseLinkRepository);
        verifyNoInteractions(caseLinkService);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void shouldAuditCaseReferenceAndDeletedLinkCount(int deletedLinks) {
        givenReadableMigrationCase(beftaProfiles(false), true, true);
        when(caseLinkRepository.deleteAllByCaseReference(Long.valueOf(MIGRATION_CASE_REFERENCE)))
            .thenReturn(deletedLinks);
        AspectJProxyFactory factory = new AspectJProxyFactory(testingSupportController);
        factory.addAspect(new AuditAspect());
        TestingSupportController auditedController = factory.getProxy();

        AuditContextHolder.remove();
        try {
            auditedController.deleteCaseLinks(MIGRATION_CASE_REFERENCE);

            AuditContext context = AuditContextHolder.getAuditContext();
            assertThat(context).isNotNull();
            assertThat(context.getAuditOperationType()).isEqualTo(AuditOperationType.MIGRATION);
            assertThat(context.getCaseId()).isEqualTo(MIGRATION_CASE_REFERENCE);
            assertThat(context.getEventName()).isEqualTo("Delete case links (deletedLinks=" + deletedLinks + ")");
        } finally {
            AuditContextHolder.remove();
        }
    }

    @ParameterizedTest(name = "readOnlyProfile={0}, typeAllowsUpdate={1}, stateAllowsUpdate={2}")
    @CsvSource({"true, true, true", "false, false, true", "false, true, false"})
    void shouldKeepLinksWhenCallerCannotUpdateCase(boolean readOnlyProfile, boolean typeAllowsUpdate,
                                                    boolean stateAllowsUpdate) {
        givenReadableMigrationCase(beftaProfiles(readOnlyProfile), typeAllowsUpdate, stateAllowsUpdate);

        assertThrows(ForbiddenException.class,
            () -> testingSupportController.deleteCaseLinks(MIGRATION_CASE_REFERENCE));

        verifyNoInteractions(caseLinkRepository);
    }

    private Set<AccessProfile> beftaProfiles(boolean readOnly) {
        return Set.of(AccessProfile.builder().accessProfile(BEFTA_MASTER_ROLE).readOnly(readOnly).build());
    }

    private CaseTypeDefinition givenReadableMigrationCase(Set<AccessProfile> profiles, boolean typeAllowsUpdate,
                                                         boolean stateAllowsUpdate) {
        CaseDetails caseDetails = new CaseDetails();
        caseDetails.setId("123");
        caseDetails.setJurisdiction("BEFTA_MASTER");
        caseDetails.setCaseTypeId(MIGRATION_CASE_TYPE);
        caseDetails.setState(CASE_CREATED);
        CaseTypeDefinition definition = newCaseType().withId(MIGRATION_CASE_TYPE)
            .withAcl(anAcl().withRole(BEFTA_MASTER_ROLE).withRead(true).withUpdate(typeAllowsUpdate).build())
            .withState(newState().withId(CASE_CREATED)
                .withAcl(anAcl().withRole(BEFTA_MASTER_ROLE).withRead(true).withUpdate(stateAllowsUpdate).build())
                .build())
            .build();
        when(userRepository.anyRoleEqualsTo(BEFTA_MASTER_ROLE)).thenReturn(true);
        when(getCaseOperation.execute(MIGRATION_CASE_REFERENCE)).thenReturn(Optional.of(caseDetails));
        when(caseAccessService.getAccessProfilesByCaseReference(MIGRATION_CASE_REFERENCE)).thenReturn(profiles);
        when(caseDefinitionRepository.getCaseType(MIGRATION_CASE_TYPE)).thenReturn(definition);
        return definition;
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
