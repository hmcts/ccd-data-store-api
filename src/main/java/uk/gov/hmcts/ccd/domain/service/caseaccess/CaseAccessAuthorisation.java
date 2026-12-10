package uk.gov.hmcts.ccd.domain.service.caseaccess;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.ccd.ApplicationParams;
import uk.gov.hmcts.ccd.data.casedetails.CachedCaseDetailsRepository;
import uk.gov.hmcts.ccd.data.casedetails.CaseDetailsRepository;
import uk.gov.hmcts.ccd.data.user.CachedUserRepository;
import uk.gov.hmcts.ccd.data.user.UserRepository;
import uk.gov.hmcts.ccd.domain.service.cauroles.rolevalidator.CaseAssignedUserRoleValidator;
import uk.gov.hmcts.ccd.domain.service.common.CaseAccessService;

import java.util.List;

@Component("caseAccessAuthorisation")
public class CaseAccessAuthorisation {

    private final CaseDetailsRepository caseDetailsRepository;
    private final CaseAccessService caseAccessService;
    private final CaseAssignedUserRoleValidator targetUserRoleValidator;
    private final UserRepository userRepository;
    private final ApplicationParams applicationParams;

    public CaseAccessAuthorisation(
        @Qualifier(CachedCaseDetailsRepository.QUALIFIER) CaseDetailsRepository caseDetailsRepository,
        CaseAccessService caseAccessService,
        @Qualifier("default") CaseAssignedUserRoleValidator targetUserRoleValidator,
        @Qualifier(CachedUserRepository.QUALIFIER) UserRepository userRepository,
        ApplicationParams applicationParams
    ) {
        this.caseDetailsRepository = caseDetailsRepository;
        this.caseAccessService = caseAccessService;
        this.targetUserRoleValidator = targetUserRoleValidator;
        this.userRepository = userRepository;
        this.applicationParams = applicationParams;
    }

    public boolean mayGrantCaseUser(String jurisdictionId, String caseReference, String targetUserId) {
        boolean hasAccessManagementAuthority = userRepository.anyRoleEqualsAnyOf(
            applicationParams.getCcdAccessControlCrossJurisdictionRoles());
        if (!hasAccessManagementAuthority || !targetUserRoleValidator.canAccessUserCaseRoles(
            List.of(targetUserId))) {
            return false;
        }

        return caseDetailsRepository.findByReference(jurisdictionId, Long.valueOf(caseReference))
            .map(caseAccessService::canUserAccess)
            .orElse(false);
    }
}
