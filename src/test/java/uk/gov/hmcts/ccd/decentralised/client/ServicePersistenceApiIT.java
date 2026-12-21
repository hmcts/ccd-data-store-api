package uk.gov.hmcts.ccd.decentralised.client;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.http.Fault;
import feign.FeignException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import uk.gov.hmcts.ccd.WireMockBaseTest;
import uk.gov.hmcts.ccd.decentralised.dto.DecentralisedCaseEvent;
import uk.gov.hmcts.ccd.domain.model.std.SupplementaryDataUpdateRequest;

import jakarta.inject.Inject;
import java.net.URI;
import java.util.List;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@ExtendWith(OutputCaptureExtension.class)
public class ServicePersistenceApiIT extends WireMockBaseTest {

    private static final String SERVICE_PERSISTENCE_API_PATH = "/ccd-persistence/cases";
    private static final Long CASE_REFERENCE = 1234567890123456L;
    private static final String SUPPLEMENTARY_DATA_PATH =
        SERVICE_PERSISTENCE_API_PATH + "/" + CASE_REFERENCE + "/supplementary-data";
    private static final UUID IDEMPOTENCY_KEY = UUID.randomUUID();

    @Inject
    private ServicePersistenceAPI api;

    private URI serviceUri;

    @BeforeEach
    public void setUp() {
        serviceUri = URI.create(hostUrl);
    }

    @AfterEach
    public void tearDown() {
        wireMockServer.resetAll();
    }

    @Test
    public void shouldNotLogLoadBalancerWarnings(CapturedOutput output) {
        stubFor(WireMock.get(urlPathEqualTo(SERVICE_PERSISTENCE_API_PATH)).willReturn(okJson("[]")));
        stubFor(WireMock.post(urlEqualTo(SERVICE_PERSISTENCE_API_PATH)).willReturn(okJson("{}").withStatus(201)));

        api.getCases(serviceUri, List.of(CASE_REFERENCE));
        api.submitEvent(serviceUri, IDEMPOTENCY_KEY.toString(),
            null, DecentralisedCaseEvent.builder().build());

        assertThat(output.getAll())
            .doesNotContain("No servers available for service")
            .doesNotContain("Service instance was not resolved");
    }

    @Test
    public void getCases_shouldNotBeRetriedByLoadBalancer_whenConnectionReset() {
        stubFor(WireMock.get(urlPathEqualTo(SERVICE_PERSISTENCE_API_PATH))
            .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        assertThrows(FeignException.class, () -> api.getCases(serviceUri, List.of(CASE_REFERENCE)));

        verifyWireMock(6, getRequestedFor(urlPathEqualTo(SERVICE_PERSISTENCE_API_PATH)));
    }

    @Test
    public void updateSupplementaryData_shouldOnlyBeRetriedByFeign_whenConnectionReset() {
        stubFor(WireMock.post(urlEqualTo(SUPPLEMENTARY_DATA_PATH))
            .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        assertThrows(FeignException.class, () -> api.updateSupplementaryData(serviceUri, CASE_REFERENCE,
            new SupplementaryDataUpdateRequest()));

        verifyWireMock(3, postRequestedFor(urlEqualTo(SUPPLEMENTARY_DATA_PATH)));
    }
}
