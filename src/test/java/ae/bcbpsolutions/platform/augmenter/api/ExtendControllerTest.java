package ae.bcbpsolutions.platform.augmenter.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ae.bcbpsolutions.platform.augmenter.extend.ExtendService;
import ae.bcbpsolutions.platform.augmenter.limits.ConcurrencyGate;
import ae.bcbpsolutions.platform.augmenter.observability.AugmentMetrics;
import ae.bcbpsolutions.platform.augmenter.testsupport.BtFactory;
import ae.bcbpsolutions.platform.augmenter.testsupport.PkiServer;
import ae.bcbpsolutions.platform.augmenter.testsupport.Stack;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** LLD 4.1, 4.2, 5 step 1 and 2: admission, error bodies, status codes. */
class ExtendControllerTest {
    @TempDir
    Path dir;
    Stack stack;
    byte[] bt;
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    ConcurrencyGate gate = new ConcurrencyGate(1, Duration.ofMillis(30));

    @BeforeEach
    void setUp() throws Exception {
        stack = new Stack(dir);
        bt = BtFactory.signBT(stack.pki, BtFactory.pdf("plain"));
    }

    @AfterEach
    void tearDown() {
        stack.close();
    }

    MockMvc mvc(final ExtendService svc, final long max) {
        return MockMvcBuilders.standaloneSetup(new ExtendController(svc, gate, new AugmentMetrics(registry, gate), max)).build();
    }

    MockHttpServletResponse call(final MockMvc m, final byte[] body, final String contentType) throws Exception {
        return m.perform(post("/v1/extend").contentType(contentType).content(body)).andReturn().getResponse();
    }

    double count(final String code) {
        return registry.find("platform.pades.augment.requests").tag("code", code).counters().stream().mapToDouble(c -> c.count()).sum();
    }

    @Test
    void successReturnsThePdfWithItsContentType() throws Exception {
        MockHttpServletResponse r = call(mvc(stack.service(), 1 << 20), bt, "application/pdf");
        assertThat(r.getStatus()).isEqualTo(200);
        assertThat(r.getContentType()).isEqualTo("application/pdf");
        assertThat(Arrays.equals(bt, 0, bt.length, r.getContentAsByteArray(), 0, bt.length)).isTrue();
        assertThat(r.getContentAsByteArray().length).isGreaterThan(bt.length);
        assertThat(registry.find("platform.pades.augment.requests").tag("outcome", "success").counter().count()).isEqualTo(1.0);
        assertThat(gate.inflight()).isZero();
    }

    @Test
    void wrongContentTypeIsBadInput() throws Exception {
        MockHttpServletResponse r = call(mvc(stack.service(), 1 << 20), bt, "text/plain");
        assertThat(r.getStatus()).isEqualTo(400);
        assertThat(r.getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
        assertThat(r.getContentAsString()).contains("\"code\":\"bad_input\"").doesNotContain("chain");
        assertThat(count("bad_input")).isEqualTo(1.0);
    }

    @Test
    void missingContentTypeIsBadInput() throws Exception {
        MockHttpServletResponse r = mvc(stack.service(), 1 << 20).perform(post("/v1/extend").content(bt)).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(400);
    }

    @Test
    void declaredOversizeIs413BeforeReading() throws Exception {
        MockHttpServletResponse r = mvc(stack.service(), 100).perform(post("/v1/extend").contentType("application/pdf")
                .content(new byte[1000])).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(413);
        assertThat(r.getContentAsString()).contains("bad_input");
    }

    @Test
    void lyingContentLengthIsStillCapped() throws Exception {
        MockHttpServletResponse r = mvc(stack.service(), 100).perform(post("/v1/extend").contentType("application/pdf")
                .header("Content-Length", "5").content(new byte[500])).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(413);
    }

    @Test
    void notAPdfIsBadInput400() throws Exception {
        MockHttpServletResponse r = call(mvc(stack.service(), 1 << 20), "nope".getBytes(), "application/pdf");
        assertThat(r.getStatus()).isEqualTo(400);
        assertThat(r.getContentAsString()).contains("bad_input");
    }

    @Test
    void revokedCarriesTheChain422() throws Exception {
        stack.server.ocsp.put("tsa", PkiServer.Ocsp.REVOKED);
        MockHttpServletResponse r = call(mvc(stack.service(), 1 << 20), bt, "application/pdf");
        assertThat(r.getStatus()).isEqualTo(422);
        assertThat(r.getContentAsString()).contains("\"code\":\"revoked\"").contains("\"chain\":\"tsa\"");
        assertThat(count("revoked")).isEqualTo(1.0);
    }

    @Test
    void evidenceUnavailableIs503WithoutChain() throws Exception {
        stack.server.ocsp.put("seal", PkiServer.Ocsp.DOWN);
        MockHttpServletResponse r = call(mvc(stack.service(), 1 << 20), bt, "application/pdf");
        assertThat(r.getStatus()).isEqualTo(503);
        assertThat(r.getContentAsString()).contains("evidence_unavailable").doesNotContain("chain");
    }

    @Test
    void noSlotIsUnavailable503() throws Exception {
        try (ConcurrencyGate.Permit held = gate.tryAcquire()) {
            assertThat(held).isNotNull();
            MockHttpServletResponse r = call(mvc(stack.service(), 1 << 20), bt, "application/pdf");
            assertThat(r.getStatus()).isEqualTo(503);
            assertThat(r.getContentAsString()).contains("\"code\":\"unavailable\"");
        }
        assertThat(gate.inflight()).isZero();
    }

    @Test
    void selfCheckFailureIs500() throws Exception {
        ExtendService bad = stack.service(pdf -> Arrays.copyOf(pdf, pdf.length + 1));
        MockHttpServletResponse r = call(mvc(bad, 1 << 20), bt, "application/pdf");
        assertThat(r.getStatus()).isEqualTo(500);
        assertThat(r.getContentAsString()).contains("unavailable");
    }

    @Test
    void unexpectedExceptionIs500AndReleasesTheSlot() throws Exception {
        ExtendService boom = mock(ExtendService.class);
        when(boom.extend(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenThrow(new IllegalStateException("secret internals"));
        MockHttpServletResponse r = call(mvc(boom, 1 << 20), bt, "application/pdf");
        assertThat(r.getStatus()).isEqualTo(500);
        assertThat(r.getContentAsString()).contains("unavailable").doesNotContain("secret internals");
        assertThat(gate.inflight()).isZero();
    }
}
