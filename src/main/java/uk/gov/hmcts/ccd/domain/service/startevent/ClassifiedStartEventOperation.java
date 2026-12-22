package uk.gov.hmcts.ccd.domain.service.startevent;

import java.util.HashMap;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.collect.Maps;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import uk.gov.hmcts.ccd.data.definition.CachedCaseDefinitionRepository;
import uk.gov.hmcts.ccd.data.definition.CaseDefinitionRepository;
import uk.gov.hmcts.ccd.data.draft.CachedDraftGateway;
import uk.gov.hmcts.ccd.data.draft.DraftGateway;
import uk.gov.hmcts.ccd.domain.model.callbacks.StartEventResult;
import uk.gov.hmcts.ccd.domain.model.casedataaccesscontrol.AccessProfile;
import uk.gov.hmcts.ccd.domain.model.definition.CaseDetails;
import uk.gov.hmcts.ccd.domain.model.definition.CaseTypeDefinition;
import uk.gov.hmcts.ccd.domain.model.draft.Draft;
import uk.gov.hmcts.ccd.domain.service.casedataaccesscontrol.NoCacheCaseDataAccessControl;
import uk.gov.hmcts.ccd.domain.service.common.CaseDataService;
import uk.gov.hmcts.ccd.domain.service.common.SecurityClassificationServiceImpl;
import uk.gov.hmcts.ccd.domain.service.getcase.CaseNotFoundException;
import uk.gov.hmcts.ccd.domain.service.startevent.IsolatedStartEventOperation.ClassifiedResult;
import uk.gov.hmcts.ccd.endpoint.exceptions.ValidationException;

@Service
@Qualifier("classified")
public class ClassifiedStartEventOperation implements IsolatedStartEventOperation<ClassifiedResult> {
    private static final HashMap<String, JsonNode> EMPTY_DATA_CLASSIFICATION = Maps.newHashMap();
    private final IsolatedStartEventOperation<StartEventResult> startEventOperation;
    private final SecurityClassificationServiceImpl classificationService;
    private final CaseDefinitionRepository caseDefinitionRepository;
    private final CaseDataService caseDataService;
    private final DraftGateway draftGateway;
    private final NoCacheCaseDataAccessControl responseAccess;

    public ClassifiedStartEventOperation(@Qualifier("default")
                                         IsolatedStartEventOperation<StartEventResult> startEventOperation,
                                         SecurityClassificationServiceImpl classificationService,
                                         @Qualifier(CachedCaseDefinitionRepository.QUALIFIER)
                                         final CaseDefinitionRepository caseDefinitionRepository,
                                         final CaseDataService caseDataService,
                                         @Qualifier(CachedDraftGateway.QUALIFIER) final DraftGateway draftGateway,
                                         @Lazy NoCacheCaseDataAccessControl responseAccess) {
        this.startEventOperation = startEventOperation;
        this.classificationService = classificationService;
        this.caseDefinitionRepository = caseDefinitionRepository;
        this.caseDataService = caseDataService;
        this.draftGateway = draftGateway;
        this.responseAccess = responseAccess;
    }

    @Override
    public StartEventResult triggerStartForCaseType(String caseTypeId, String eventId, Boolean ignoreWarning) {
        return startEventOperation.triggerStartForCaseType(caseTypeId,
                                                           eventId,
                                                           ignoreWarning);
    }

    @Override
    public StartEventResult triggerStartForCase(String caseReference, String eventId, Boolean ignoreWarning) {
        return classify(caseReference, startEventOperation.triggerStartForCase(caseReference, eventId, ignoreWarning),
            classificationService::applyClassification);
    }

    @Override
    public ClassifiedResult triggerStartOnCaseCopy(String caseReference, String eventId, Boolean ignoreWarning) {
        StartEventResult result = startEventOperation.triggerStartOnCaseCopy(caseReference, eventId, ignoreWarning);
        CaseDetails details = result.getCaseDetails();
        Set<AccessProfile> profiles = details == null ? Set.of()
            : responseAccess.generateAccessProfilesByCaseDetails(details);
        classify(caseReference, result, current -> classificationService.applyUserClassifications(current,
            responseAccess.getUserClassifications(current, profiles)));
        return new ClassifiedResult(result, profiles);
    }

    @Override
    public StartEventResult triggerStartForDraft(String draftReference,
                                                 Boolean ignoreWarning) {
        final CaseDetails caseDetails = draftGateway.getCaseDetails(Draft.stripId(draftReference));
        return classify(draftReference,
            deduceDefaultClassificationsForDraft(startEventOperation
                .triggerStartForDraft(draftReference, ignoreWarning), caseDetails.getCaseTypeId()),
            classificationService::applyClassification);
    }

    private StartEventResult deduceDefaultClassificationsForDraft(StartEventResult startEventResult,
                                                                  String caseTypeId) {
        CaseDetails caseDetails = startEventResult.getCaseDetails();
        deduceDefaultClassificationIfCaseDetailsPresent(caseTypeId, caseDetails);
        return startEventResult;
    }

    private void deduceDefaultClassificationIfCaseDetailsPresent(String caseTypeId, CaseDetails caseDetails) {
        if (null != caseDetails) {
            final CaseTypeDefinition caseTypeDefinition = caseDefinitionRepository.getCaseType(caseTypeId);
            if (caseTypeDefinition == null) {
                throw new ValidationException("Cannot find case type definition for " + caseTypeId);
            }
            caseDetails.setSecurityClassification(caseTypeDefinition.getSecurityClassification());
            caseDetails.setDataClassification(caseDataService.getDefaultSecurityClassifications(caseTypeDefinition,
                caseDetails.getData(),
                EMPTY_DATA_CLASSIFICATION));
        }
    }

    private StartEventResult classify(String reference, StartEventResult result,
                                      Function<CaseDetails, Optional<CaseDetails>> classifyCase) {
        if (result.getCaseDetails() != null) {
            result.setCaseDetails(classifyCase.apply(result.getCaseDetails())
                .orElseThrow(() -> new CaseNotFoundException(reference)));
        }
        return result;
    }
}
