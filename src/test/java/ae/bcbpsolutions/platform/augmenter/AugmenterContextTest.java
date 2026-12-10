package ae.bcbpsolutions.platform.augmenter;

import static org.assertj.core.api.Assertions.assertThat;

import ae.bcbpsolutions.platform.augmenter.limits.ReadinessGate;
import ae.bcbpsolutions.platform.augmenter.testsupport.BtFactory;
import ae.bcbpsolutions.platform.augmenter.testsupport.Env;
import ae.bcbpsolutions.platform.augmenter.testsupport.PkiServer;
import ae.bcbpsolutions.platform.augmenter.testsupport.TestPki;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The whole service in one context: configuration, wiring, API port, management port, metrics, readiness. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "management.prometheus.metrics.export.enabled=true") // tests switch metrics export off by default
class AugmenterContextTest {
    static TestPki pki;
    static PkiServer server;

    @DynamicPropertySource
    static void props(final DynamicPropertyRegistry r) throws Exception {
        int port = PkiServer.freePort();
        pki = new TestPki("http://127.0.0.1:" + port);
        server = new PkiServer(pki, port);
        Path dir = Files.createTempDirectory("aug-ctx");
        Map<String, String> env = Env.valid(dir, pki, "http://127.0.0.1:" + port + "/");
        env.forEach((k, v) -> r.add(k, () -> v));
        r.add("AUGMENTER_PORT", () -> "0");
        r.add("AUGMENTER_MANAGEMENT_PORT", () -> "0");
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @Autowired
    TestRestTemplate rest;
    @LocalManagementPort
    int managementPort;
    @Autowired
    ReadinessGate readiness;

    @Test
    void servesExtendHealthReadinessAndMetrics() throws Exception {
        byte[] bt = BtFactory.signBT(pki, BtFactory.pdf("ctx"));
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_PDF);
        ResponseEntity<byte[]> ok = rest.exchange("/v1/extend", HttpMethod.POST, new HttpEntity<>(bt, h), byte[].class);
        assertThat(ok.getStatusCode().value()).isEqualTo(200);
        assertThat(ok.getBody()).hasSizeGreaterThan(bt.length);

        ResponseEntity<String> bad = rest.exchange("/v1/extend", HttpMethod.POST, new HttpEntity<>("x".getBytes(), h), String.class);
        assertThat(bad.getStatusCode().value()).isEqualTo(400);
        assertThat(bad.getBody()).contains("bad_input");

        String m = "http://localhost:" + managementPort;
        assertThat(rest.getForEntity(m + "/healthz", String.class).getStatusCode().value()).isEqualTo(200);
        assertThat(rest.getForEntity(m + "/readyz", String.class).getStatusCode().value()).isEqualTo(200);
        String metrics = rest.getForObject(m + "/metrics", String.class);
        assertThat(metrics).contains("platform_pades_augment_requests_total{")
                .contains("platform_pades_augment_duration_seconds_bucket")
                .contains("platform_pades_augment_inflight")
                .contains("platform_dependency_request_seconds_bucket")
                .contains("platform_pades_augment_crl_cache_entries")
                .contains("domain=\"platform\"").contains("service=\"platform-pades-augmenter\"").contains("environment=\"dev\"");

        readiness.beginShutdown(); // SIGTERM: readiness false first
        assertThat(rest.getForEntity(m + "/readyz", String.class).getStatusCode().value()).isEqualTo(503);
        assertThat(rest.getForEntity(m + "/healthz", String.class).getStatusCode().value()).isEqualTo(200); // still alive
        ResponseEntity<String> late = rest.exchange("/v1/extend", HttpMethod.POST, new HttpEntity<>(bt, h), String.class);
        assertThat(late.getStatusCode().value()).isEqualTo(503);
        assertThat(late.getBody()).contains("unavailable");
    }
}
