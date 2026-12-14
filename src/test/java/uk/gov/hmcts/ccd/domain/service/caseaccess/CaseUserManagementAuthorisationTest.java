package uk.gov.hmcts.ccd.domain.service.caseaccess;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import uk.gov.hmcts.ccd.data.user.UserRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CaseUserManagementAuthorisationTest {

    private static final String CALLER_USER_ID = "caller-user";
    private static final String TARGET_USER_ID = "target-user";

    @Mock
    private UserRepository userRepository;

    @Test
    void shouldAllowManagingAnotherUser() {
        when(userRepository.getUserId()).thenReturn(CALLER_USER_ID);
        CaseUserManagementAuthorisation authorisation = new CaseUserManagementAuthorisation(userRepository);

        assertThat(authorisation.mayManageTarget(List.of(TARGET_USER_ID))).isTrue();
    }

    @Test
    void shouldDenyManagingOwnRoles() {
        when(userRepository.getUserId()).thenReturn(CALLER_USER_ID);
        CaseUserManagementAuthorisation authorisation = new CaseUserManagementAuthorisation(userRepository);

        assertThat(authorisation.mayManageTarget(List.of(CALLER_USER_ID))).isFalse();
    }

    @Test
    void shouldDenyEmptyOrMultipleTargets() {
        CaseUserManagementAuthorisation authorisation = new CaseUserManagementAuthorisation(userRepository);

        assertThat(authorisation.mayManageTarget(List.of())).isFalse();
        assertThat(authorisation.mayManageTarget(List.of(TARGET_USER_ID, "other-user"))).isFalse();
    }
}
