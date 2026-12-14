package uk.gov.hmcts.ccd.domain.service.caseaccess;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.ccd.ApplicationParams;
import uk.gov.hmcts.ccd.data.casedetails.CachedCaseDetailsRepository;
import uk.gov.hmcts.ccd.data.casedetails.CaseDetailsRepository;
import uk.gov.hmcts.ccd.data.user.CachedUserRepository;
import uk.gov.hmcts.ccd.data.user.UserRepository;
import uk.gov.hmcts.ccd.domain.service.getcase.AuthorisedGetCaseOperation;

import java.util.List;

@Component("caseAccessAuthorisation")
public class CaseAccessAuthorisation {

    private final CaseDetailsRepository caseDetailsRepository;
    private final AuthorisedGetCaseOperation authorisedGetCaseOperation;
    private final CaseUserManagementAuthorisation caseUserManagementAuthorisation;
    private final UserRepository userRepository;
    private final ApplicationParams applicationParams;

    public CaseAccessAuthorisation(
        @Qualifier(CachedCaseDetailsRepository.QUALIFIER) CaseDetailsRepository caseDetailsRepository,
        @Qualifier("authorised")
        AuthorisedGetCaseOperation authorisedGetCaseOperation,
        CaseUserManagementAuthorisation caseUserManagementAuthorisation,
        @Qualifier(CachedUserRepository.QUALIFIER) UserRepository userRepository,
        ApplicationParams applicationParams
    ) {
        this.caseDetailsRepository = caseDetailsRepository;
        this.authorisedGetCaseOperation = authorisedGetCaseOperation;
        this.caseUserManagementAuthorisation = caseUserManagementAuthorisation;
        this.userRepository = userRepository;
        this.applicationParams = applicationParams;
    }

    public boolean mayGrantCaseUser(String jurisdictionId, String caseReference, String targetUserId) {
        boolean hasAccessManagementAuthority = userRepository.anyRoleEqualsAnyOf(
            applicationParams.getCcdAccessControlCrossJurisdictionRoles());
        if (!hasAccessManagementAuthority
            || !caseUserManagementAuthorisation.mayManageTarget(List.of(targetUserId))) {
            return false;
        }

        return caseDetailsRepository.findByReference(jurisdictionId, Long.valueOf(caseReference)).isPresent()
            && authorisedGetCaseOperation.execute(caseReference).isPresent();
    }
}
