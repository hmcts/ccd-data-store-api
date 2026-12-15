package uk.gov.hmcts.ccd.v2.external.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.inject.Inject;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.type.BasicTypeReference;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uk.gov.hmcts.ccd.auditlog.AuditOperationType;
import uk.gov.hmcts.ccd.auditlog.LogAudit;
import uk.gov.hmcts.ccd.data.caseclosed.DateCaseClosedEntity;
import uk.gov.hmcts.ccd.data.caseclosed.DateCaseClosedRepository;
import uk.gov.hmcts.ccd.data.caselinking.CaseLinkRepository;
import uk.gov.hmcts.ccd.data.definition.CachedCaseDefinitionRepository;
import uk.gov.hmcts.ccd.data.definition.CaseDefinitionRepository;
import uk.gov.hmcts.ccd.data.user.CachedUserRepository;
import uk.gov.hmcts.ccd.data.user.UserRepository;
import uk.gov.hmcts.ccd.domain.model.casedataaccesscontrol.AccessProfile;
import uk.gov.hmcts.ccd.domain.model.caselinking.CaseLinksResource;
import uk.gov.hmcts.ccd.domain.model.definition.CaseDetails;
import uk.gov.hmcts.ccd.domain.model.definition.CaseTypeDefinition;
import uk.gov.hmcts.ccd.domain.service.caselinking.CaseLinkService;
import uk.gov.hmcts.ccd.domain.service.common.AccessControlService;
import uk.gov.hmcts.ccd.domain.service.common.CaseAccessService;
import uk.gov.hmcts.ccd.domain.service.getcase.GetCaseOperation;
import uk.gov.hmcts.ccd.endpoint.exceptions.ForbiddenException;
import uk.gov.hmcts.ccd.v2.V2;

import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static uk.gov.hmcts.ccd.domain.service.common.AccessControlService.CAN_UPDATE;

@RestController
@RequestMapping(path = "/testing-support")
@ConditionalOnProperty(value = "testing.support.endpoint.enabled", havingValue = "true")
@Slf4j
public class TestingSupportController {

    private static final String CASE_LINK_MIGRATION_TEST_ROLE = "caseworker-befta_master";
    private static final String CASE_LINK_MIGRATION_JURISDICTION = "BEFTA_MASTER";
    private static final String CASE_LINK_MIGRATION_CASE_TYPE = "FT_CaseLinkMigration";

    private final CaseLinkService caseLinkService;

    private final SessionFactory sessionFactory;

    private final DateCaseClosedRepository dateCaseClosedRepository;

    private final GetCaseOperation getCaseOperation;

    private final UserRepository userRepository;

    private final CaseLinkRepository caseLinkRepository;
    private final CaseDefinitionRepository caseDefinitionRepository;
    private final CaseAccessService caseAccessService;
    private final AccessControlService accessControlService;

    @Inject
    public TestingSupportController(CaseLinkService caseLinkService,
                                    SessionFactory sessionFactory,
                                    DateCaseClosedRepository dateCaseClosedRepository,
                                    @Qualifier("authorised") GetCaseOperation getCaseOperation,
                                    @Qualifier(CachedUserRepository.QUALIFIER) UserRepository userRepository,
                                    CaseLinkRepository caseLinkRepository,
                                    @Qualifier(CachedCaseDefinitionRepository.QUALIFIER)
                                    CaseDefinitionRepository caseDefinitionRepository,
                                    CaseAccessService caseAccessService,
                                    AccessControlService accessControlService) {
        this.caseLinkService = caseLinkService;
        this.sessionFactory = sessionFactory;
        this.dateCaseClosedRepository = dateCaseClosedRepository;
        this.getCaseOperation = getCaseOperation;
        this.userRepository = userRepository;
        this.caseLinkRepository = caseLinkRepository;
        this.caseDefinitionRepository = caseDefinitionRepository;
        this.caseAccessService = caseAccessService;
        this.accessControlService = accessControlService;
    }

    @GetMapping(
        path = "/case-link/{caseReference}",
        headers = {
            V2.EXPERIMENTAL_HEADER
        }
    )
    public ResponseEntity<CaseLinksResource> getCaseLink(@PathVariable("caseReference") String caseReference) {
        return ResponseEntity.ok(CaseLinksResource.builder()
                                    .caseLinks(caseLinkService.findCaseLinks(caseReference))
                                    .build());
    }

    @DeleteMapping(path = "/case-link/{caseReference}", headers = V2.EXPERIMENTAL_HEADER)
    @Operation(summary = "Remove outgoing case links to prepare a case for migration functional tests")
    @ApiResponse(responseCode = "200", description = "Case data ID and number of deleted links")
    @ApiResponse(responseCode = "403",
        description = "Caller lacks the BEFTA test role or update access to the case type or current state")
    @ApiResponse(responseCode = "404", description = "Migration test case not available to the caller")
    @LogAudit(operationType = AuditOperationType.MIGRATION, caseId = "#caseReference",
        eventName = "#result.body == null ? null : "
            + "'Delete case links (deletedLinks=' + #result.body['deletedLinks'] + ')'")
    public ResponseEntity<Map<String, Long>> deleteCaseLinks(@PathVariable("caseReference") String caseReference) {
        if (!userRepository.anyRoleEqualsTo(CASE_LINK_MIGRATION_TEST_ROLE)) {
            throw new ForbiddenException();
        }

        return getCaseOperation.execute(caseReference)
            .filter(caseDetails -> CASE_LINK_MIGRATION_JURISDICTION.equals(caseDetails.getJurisdiction())
                && CASE_LINK_MIGRATION_CASE_TYPE.equals(caseDetails.getCaseTypeId()))
            .map(caseDetails -> {
                requireUpdateAccess(caseReference, caseDetails);
                Long caseDataId = Long.valueOf(caseDetails.getId());
                long deletedLinks = caseLinkRepository.deleteAllByCaseReference(Long.valueOf(caseReference));
                return ResponseEntity.ok(Map.of("caseDataId", caseDataId, "deletedLinks", deletedLinks));
            })
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private void requireUpdateAccess(String caseReference, CaseDetails details) {
        Set<AccessProfile> profiles = caseAccessService.getAccessProfilesByCaseReference(caseReference);
        CaseTypeDefinition definition = caseDefinitionRepository.getCaseType(details.getCaseTypeId());
        if (profiles == null || profiles.isEmpty() || definition == null
            || !accessControlService.canAccessCaseTypeWithCriteria(definition, profiles, CAN_UPDATE)
            || !accessControlService.canAccessCaseStateWithCriteria(
                details.getState(), definition, profiles, CAN_UPDATE)) {
            throw new ForbiddenException();
        }
    }

    @DeleteMapping(value = "/cleanup-case-type/{changeId}")
    @Operation(summary = "Delete a list of Case Type Schemas", description = "Blank body response.\n")
    @ApiResponse(responseCode = "204", description = "Success")
    @ApiResponse(responseCode = "404", description = "Unable to find case type")
    @ApiResponse(responseCode = "500", description = "Unexpected error")
    public void dataCaseTypeIdDelete(
        @Parameter(name = "Change ID", required = true) @PathVariable("changeId") BigInteger changeId,
        @Parameter(name = "Case Type ID", required = true) @RequestParam("caseTypeIds") String caseTypeIds) {
        log.info("Invoked for changeId {} and caseTypeIds {} ", changeId, caseTypeIds);

        var caseIdList = Arrays.stream(caseTypeIds.split(",")).toList();
        var caseTypesWithChangeIds = caseIdList.stream().map(caseTypeId -> caseTypeId + "-" + changeId).toList();

        Session session = sessionFactory.openSession();

        executeSql(
            session,
            "DELETE FROM case_link WHERE case_type_id IN (:caseTypeReferences)",
            "caseTypeReferences",
            caseTypesWithChangeIds,
            StandardBasicTypes.STRING);
        executeSql(
            session,
            "DELETE FROM case_event WHERE case_type_id IN (:caseTypeReferences)",
            "caseTypeReferences",
            caseTypesWithChangeIds,
            StandardBasicTypes.STRING);
        executeSql(
            session,
            "DELETE FROM date_case_closed WHERE ccd_case_number IN ("
                + "SELECT reference FROM case_data WHERE case_type_id IN (:caseTypeReferences)"
                + ")",
            "caseTypeReferences",
            caseTypesWithChangeIds,
            StandardBasicTypes.STRING);
        executeSql(
            session,
            "DELETE FROM case_data WHERE case_type_id IN (:caseTypeReferences)",
            "caseTypeReferences",
            caseTypesWithChangeIds,
            StandardBasicTypes.STRING);

        session.close();
        log.info("Deleted records for changeId {} and caseTypeIds {} ", changeId, caseTypeIds);
    }

    @PostMapping(value = "/date-case-closed", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Create a DATE_CASE_CLOSED record for functional tests")
    @ApiResponse(responseCode = "201", description = "Success")
    public ResponseEntity<DateCaseClosedEntity> dateCaseClosedPost(@RequestBody DateCaseClosedRequest request) {
        DateCaseClosedEntity entity = new DateCaseClosedEntity();
        entity.setCcdCaseNumber(request.getCcdCaseNumber());
        entity.setState(request.getState());
        entity.setStateCategory(request.getStateCategory());
        entity.setStateChangeDate(request.getStateChangeDate());

        return ResponseEntity.status(HttpStatus.CREATED).body(dateCaseClosedRepository.save(entity));
    }

    @DeleteMapping(value = "/date-case-closed")
    @Operation(summary = "Delete DATE_CASE_CLOSED records for functional tests")
    @ApiResponse(responseCode = "204", description = "Success")
    public ResponseEntity<Void> dateCaseClosedDelete(
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        @Parameter(name = "State Change Date", required = true) LocalDate stateChangeDate) {
        Session session = sessionFactory.openSession();

        session.beginTransaction();
        session.createNativeQuery(
                "DELETE FROM date_case_closed "
                    + "WHERE state_change_date < :stateChangeDateEnd")
            .setParameter("stateChangeDateEnd", Timestamp.valueOf(stateChangeDate.plusDays(1).atStartOfDay()))
            .executeUpdate();
        session.getTransaction().commit();

        session.close();

        return ResponseEntity.noContent().build();
    }

    private <T> void executeSql(Session session, String sql, String parameterName, List<T> ids,
                                BasicTypeReference<T> type) {
        session.beginTransaction();
        session.createNativeQuery(sql)
            .setParameterList(parameterName, ids, type)
            .executeUpdate();
        session.getTransaction().commit();
    }

    @Data
    public static class DateCaseClosedRequest {
        private Long ccdCaseNumber;
        private String state;
        private String stateCategory;
        private LocalDateTime stateChangeDate;
    }

}
