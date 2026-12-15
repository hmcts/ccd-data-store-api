package uk.gov.hmcts.ccd.v2.external.controller;

import org.hibernate.SessionFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import uk.gov.hmcts.ccd.data.caseclosed.DateCaseClosedRepository;
import uk.gov.hmcts.ccd.data.caselinking.CaseLinkRepository;
import uk.gov.hmcts.ccd.data.definition.CachedCaseDefinitionRepository;
import uk.gov.hmcts.ccd.data.definition.CaseDefinitionRepository;
import uk.gov.hmcts.ccd.data.user.CachedUserRepository;
import uk.gov.hmcts.ccd.data.user.UserRepository;
import uk.gov.hmcts.ccd.domain.service.caselinking.CaseLinkService;
import uk.gov.hmcts.ccd.domain.service.common.AccessControlService;
import uk.gov.hmcts.ccd.domain.service.common.CaseAccessService;
import uk.gov.hmcts.ccd.domain.service.getcase.GetCaseOperation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TestingSupportControllerMappingTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
        .withUserConfiguration(ControllerConfiguration.class)
        .withBean(RequestMappingHandlerMapping.class, RequestMappingHandlerMapping::new)
        .withBean("authorised", GetCaseOperation.class, () -> mock(GetCaseOperation.class))
        .withBean(SessionFactory.class, () -> mock(SessionFactory.class))
        .withBean(DateCaseClosedRepository.class, () -> mock(DateCaseClosedRepository.class))
        .withBean(CaseLinkService.class, () -> mock(CaseLinkService.class))
        .withBean(CaseLinkRepository.class, () -> mock(CaseLinkRepository.class))
        .withBean(CaseAccessService.class, () -> mock(CaseAccessService.class))
        .withBean(AccessControlService.class, () -> mock(AccessControlService.class));

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = {true, false})
    void shouldRegisterDeleteRouteOnlyWhenTestingSupportIsEnabled(Boolean enabled) {
        var runner = enabled == null ? contextRunner
            : contextRunner.withPropertyValues("testing.support.endpoint.enabled=" + enabled);
        runner.run(context -> {
            var mappings = context.getBean(RequestMappingHandlerMapping.class).getHandlerMethods();
            boolean registered = mappings.keySet().stream().anyMatch(mapping ->
                mapping.getMethodsCondition().getMethods().contains(RequestMethod.DELETE)
                    && mapping.getPatternValues().contains("/testing-support/case-link/{caseReference}"));
            assertThat(registered).isEqualTo(Boolean.TRUE.equals(enabled));
        });
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import(TestingSupportController.class)
    static class ControllerConfiguration {
        @Bean
        @Qualifier(CachedUserRepository.QUALIFIER)
        UserRepository userRepository() {
            return mock(UserRepository.class);
        }

        @Bean
        @Qualifier(CachedCaseDefinitionRepository.QUALIFIER)
        CaseDefinitionRepository caseDefinitionRepository() {
            return mock(CaseDefinitionRepository.class);
        }
    }
}
