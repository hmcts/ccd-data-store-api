package uk.gov.hmcts.ccd.domain.service.caseaccess;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import uk.gov.hmcts.ccd.ApplicationParams;
import uk.gov.hmcts.ccd.data.casedetails.CaseDetailsRepository;
import uk.gov.hmcts.ccd.data.user.UserRepository;
import uk.gov.hmcts.ccd.domain.model.definition.CaseDetails;
import uk.gov.hmcts.ccd.domain.service.cauroles.rolevalidator.CaseAssignedUserRoleValidator;
import uk.gov.hmcts.ccd.domain.service.common.CaseAccessService;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CaseAccessAuthorisationTest {

    private static final String JURISDICTION = "CMC";
    private static final String CASE_REFERENCE = "1234567890123456";
    private static final String TARGET_USER_ID = "target-user";
    private static final List<String> ACCESS_MANAGEMENT_ROLES = List.of("caseworker-caa");

    @Mock
    private CaseDetailsRepository caseDetailsRepository;
    @Mock
    private CaseAccessService caseAccessService;
    @Mock
    private CaseAssignedUserRoleValidator targetUserRoleValidator;
    @Mock
    private UserRepository userRepository;
    @Mock
    private ApplicationParams applicationParams;


    private CaseAccessAuthorisation authorisation;

    @BeforeEach
    void setUp() {
        authorisation = new CaseAccessAuthorisation(caseDetailsRepository, caseAccessService,
            targetUserRoleValidator, userRepository, applicationParams);
        when(applicationParams.getCcdAccessControlCrossJurisdictionRoles()).thenReturn(ACCESS_MANAGEMENT_ROLES);
    }

    @Test
    void shouldAllowWhenCallerHasAuthorityCanAccessCaseAndCanManageTargetUser() {
        CaseDetails caseDetails = mock(CaseDetails.class);
        when(userRepository.anyRoleEqualsAnyOf(ACCESS_MANAGEMENT_ROLES)).thenReturn(true);
        when(targetUserRoleValidator.canAccessUserCaseRoles(List.of(TARGET_USER_ID))).thenReturn(true);
        when(caseDetailsRepository.findByReference(JURISDICTION, Long.valueOf(CASE_REFERENCE)))
            .thenReturn(Optional.of(caseDetails));
        when(caseAccessService.canUserAccess(caseDetails)).thenReturn(true);

        assertThat(authorisation.mayGrantCaseUser(JURISDICTION, CASE_REFERENCE, TARGET_USER_ID)).isTrue();
    }

    @Test
    void shouldDenyWhenCallerHasNoAccessManagementAuthority() {
        when(userRepository.anyRoleEqualsAnyOf(ACCESS_MANAGEMENT_ROLES)).thenReturn(false);

        assertThat(authorisation.mayGrantCaseUser(JURISDICTION, CASE_REFERENCE, TARGET_USER_ID)).isFalse();
        verify(targetUserRoleValidator, never()).canAccessUserCaseRoles(List.of(TARGET_USER_ID));
        verify(caseDetailsRepository, never()).findByReference(JURISDICTION, Long.valueOf(CASE_REFERENCE));
    }

    @Test
    void shouldDenyWhenCallerCannotManageTargetUser() {
        when(userRepository.anyRoleEqualsAnyOf(ACCESS_MANAGEMENT_ROLES)).thenReturn(true);
        when(targetUserRoleValidator.canAccessUserCaseRoles(List.of(TARGET_USER_ID))).thenReturn(false);

        assertThat(authorisation.mayGrantCaseUser(JURISDICTION, CASE_REFERENCE, TARGET_USER_ID)).isFalse();
        verify(caseDetailsRepository, never()).findByReference(JURISDICTION, Long.valueOf(CASE_REFERENCE));
    }

    @Test
    void shouldDenyWhenCallerCannotAccessCase() {
        CaseDetails caseDetails = mock(CaseDetails.class);
        when(userRepository.anyRoleEqualsAnyOf(ACCESS_MANAGEMENT_ROLES)).thenReturn(true);
        when(targetUserRoleValidator.canAccessUserCaseRoles(List.of(TARGET_USER_ID))).thenReturn(true);
        when(caseDetailsRepository.findByReference(JURISDICTION, Long.valueOf(CASE_REFERENCE)))
            .thenReturn(Optional.of(caseDetails));
        when(caseAccessService.canUserAccess(caseDetails)).thenReturn(false);

        assertThat(authorisation.mayGrantCaseUser(JURISDICTION, CASE_REFERENCE, TARGET_USER_ID)).isFalse();
    }
}
