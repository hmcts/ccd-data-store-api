package uk.gov.hmcts.ccd.domain.service.caseaccess;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.ccd.data.user.CachedUserRepository;
import uk.gov.hmcts.ccd.data.user.UserRepository;

import java.util.List;

@Component("caseUserManagementAuthorisation")
public class CaseUserManagementAuthorisation {

    private final UserRepository userRepository;

    public CaseUserManagementAuthorisation(
        @Qualifier(CachedUserRepository.QUALIFIER) UserRepository userRepository
    ) {
        this.userRepository = userRepository;
    }

    public boolean mayManageTarget(List<String> targetUserIds) {
        return targetUserIds != null
            && targetUserIds.size() == 1
            && targetUserIds.get(0) != null
            && !targetUserIds.get(0).equals(userRepository.getUserId());
    }
}
