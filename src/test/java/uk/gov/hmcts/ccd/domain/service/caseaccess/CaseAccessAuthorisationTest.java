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
import uk.gov.hmcts.ccd.domain.service.getcase.AuthorisedGetCaseOperation;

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
    private AuthorisedGetCaseOperation authorisedGetCaseOperation;
    @Mock
    private CaseUserManagementAuthorisation caseUserManagementAuthorisation;
    @Mock
    private UserRepository userRepository;
    @Mock
    private ApplicationParams applicationParams;


    private CaseAccessAuthorisation authorisation;

    @BeforeEach
    void setUp() {
        authorisation = new CaseAccessAuthorisation(caseDetailsRepository, authorisedGetCaseOperation,
            caseUserManagementAuthorisation, userRepository, applicationParams);
        when(applicationParams.getCcdAccessControlCrossJurisdictionRoles()).thenReturn(ACCESS_MANAGEMENT_ROLES);
    }

    @Test
    void shouldAllowWhenCallerHasAuthorityCanAccessCaseAndCanManageTargetUser() {
        when(userRepository.anyRoleEqualsAnyOf(ACCESS_MANAGEMENT_ROLES)).thenReturn(true);
        when(caseUserManagementAuthorisation.mayManageTarget(List.of(TARGET_USER_ID))).thenReturn(true);
        when(caseDetailsRepository.findByReference(JURISDICTION, Long.valueOf(CASE_REFERENCE)))
            .thenReturn(Optional.of(mock(CaseDetails.class)));
        when(authorisedGetCaseOperation.execute(CASE_REFERENCE)).thenReturn(Optional.of(mock(CaseDetails.class)));

        assertThat(authorisation.mayGrantCaseUser(JURISDICTION, CASE_REFERENCE, TARGET_USER_ID)).isTrue();
    }

    @Test
    void shouldDenyWhenCallerHasNoAccessManagementAuthority() {
        when(userRepository.anyRoleEqualsAnyOf(ACCESS_MANAGEMENT_ROLES)).thenReturn(false);

        assertThat(authorisation.mayGrantCaseUser(JURISDICTION, CASE_REFERENCE, TARGET_USER_ID)).isFalse();
        verify(caseUserManagementAuthorisation, never()).mayManageTarget(List.of(TARGET_USER_ID));
        verify(caseDetailsRepository, never()).findByReference(JURISDICTION, Long.valueOf(CASE_REFERENCE));
        verify(authorisedGetCaseOperation, never()).execute(CASE_REFERENCE);
    }

    @Test
    void shouldDenyWhenCallerCannotManageTargetUser() {
        when(userRepository.anyRoleEqualsAnyOf(ACCESS_MANAGEMENT_ROLES)).thenReturn(true);
        when(caseUserManagementAuthorisation.mayManageTarget(List.of(TARGET_USER_ID))).thenReturn(false);

        assertThat(authorisation.mayGrantCaseUser(JURISDICTION, CASE_REFERENCE, TARGET_USER_ID)).isFalse();
        verify(caseDetailsRepository, never()).findByReference(JURISDICTION, Long.valueOf(CASE_REFERENCE));
        verify(authorisedGetCaseOperation, never()).execute(CASE_REFERENCE);
    }

    @Test
    void shouldDenyWhenCallerCannotAccessCase() {
        when(userRepository.anyRoleEqualsAnyOf(ACCESS_MANAGEMENT_ROLES)).thenReturn(true);
        when(caseUserManagementAuthorisation.mayManageTarget(List.of(TARGET_USER_ID))).thenReturn(true);
        when(caseDetailsRepository.findByReference(JURISDICTION, Long.valueOf(CASE_REFERENCE)))
            .thenReturn(Optional.of(mock(CaseDetails.class)));
        when(authorisedGetCaseOperation.execute(CASE_REFERENCE)).thenReturn(Optional.empty());

        assertThat(authorisation.mayGrantCaseUser(JURISDICTION, CASE_REFERENCE, TARGET_USER_ID)).isFalse();
    }

}
