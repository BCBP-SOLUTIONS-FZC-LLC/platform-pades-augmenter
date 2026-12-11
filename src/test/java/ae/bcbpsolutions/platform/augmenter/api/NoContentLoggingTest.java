package ae.bcbpsolutions.platform.augmenter.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import ae.bcbpsolutions.platform.augmenter.extend.ExtendService;
import ae.bcbpsolutions.platform.augmenter.limits.ConcurrencyGate;
import ae.bcbpsolutions.platform.augmenter.observability.AugmentMetrics;
import ae.bcbpsolutions.platform.augmenter.testsupport.BtFactory;
import ae.bcbpsolutions.platform.augmenter.testsupport.PkiServer;
import ae.bcbpsolutions.platform.augmenter.testsupport.Stack;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** LLD 11 item 3, 15.1: a document with a marker string goes through every path; the marker is in no log line or response. */
class NoContentLoggingTest {
    static final String MARKER = "TENDER-SECRET-MARKER-7f3a9c";
    @TempDir
    Path dir;
    Stack stack;
    ListAppender<ILoggingEvent> logs = new ListAppender<>();
    Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    final List<String> responses = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        stack = new Stack(dir);
        logs.start();
        root.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        root.detachAppender(logs);
        stack.close();
    }

    private MockMvc mvc(final ExtendService svc, final long max, final ConcurrencyGate gate) {
        return MockMvcBuilders.standaloneSetup(new ExtendController(svc, gate, new AugmentMetrics(new SimpleMeterRegistry(), gate), max)).build();
    }

    private void send(final MockMvc m, final byte[] body) throws Exception {
        MockHttpServletResponse r = m.perform(post("/v1/extend").contentType("application/pdf").content(body)).andReturn().getResponse();
        responses.add(r.getStatus() + " " + r.getContentAsString(StandardCharsets.ISO_8859_1));
    }

    private static boolean contains(final byte[] b, final String s) {
        return new String(b, StandardCharsets.ISO_8859_1).contains(s);
    }

    @Test
    void markerAppearsInNoLogLineAndNoResponseOnAnyPath() throws Exception {
        byte[] bt = BtFactory.signBT(stack.pki, BtFactory.pdf(MARKER));
        assertThat(contains(bt, MARKER)).as("the marker is really in the document").isTrue();
        ConcurrencyGate gate = new ConcurrencyGate(1, Duration.ofMillis(20));

        send(mvc(stack.service(), 1 << 22, gate), bt); // success
        stack.server.ocsp.put("seal", PkiServer.Ocsp.REVOKED);
        send(mvc(stack.service(), 1 << 22, gate), bt); // revoked signer
        stack.server.reset();
        stack.server.ocsp.put("tsa", PkiServer.Ocsp.REVOKED);
        send(mvc(stack.service(), 1 << 22, gate), bt); // revoked tsa
        stack.server.reset();
        stack.server.ocsp.put("seal", PkiServer.Ocsp.DOWN);
        send(mvc(stack.service(), 1 << 22, gate), bt); // evidence unavailable
        stack.server.reset();
        stack.server.ocsp.put("seal", PkiServer.Ocsp.STALE);
        send(mvc(stack.service(), 1 << 22, gate), bt); // stale
        stack.server.reset();
        stack.crlCache.clear(); // a cached good CRL would hide the change until its nextUpdate (LLD 6.4)
        stack.server.crl = PkiServer.Crl.REVOKE_SEAL_INT;
        send(mvc(stack.service(), 1 << 22, gate), bt); // revoked intermediate
        stack.server.reset();
        send(mvc(stack.service(pdf -> Arrays.copyOf(pdf, pdf.length + 1)), 1 << 22, gate), bt); // self-check failure
        send(mvc(stack.service(pdf -> {
            throw new IllegalStateException("failure mentioning " + MARKER, new RuntimeException("cause mentioning " + MARKER));
        }), 1 << 22, gate), bt); // unexpected
        send(mvc(stack.service(), bt.length - 1, gate), bt); // too large
        send(mvc(stack.service(), 1 << 22, gate), (MARKER + " not a pdf").getBytes(StandardCharsets.ISO_8859_1)); // bad input
        send(mvc(stack.service(), 1 << 22, gate), BtFactory.pdf(MARKER)); // unsigned: signature_count
        try (ConcurrencyGate.Permit held = gate.tryAcquire()) {
            assertThat(held).isNotNull();
            send(mvc(stack.service(), 1 << 22, gate), bt); // busy
        }

        assertThat(responses).hasSize(12);
        assertThat(responses.get(0)).startsWith("200"); // the success body is the document itself
        assertThat(responses.subList(1, responses.size())).allSatisfy(r -> assertThat(r).doesNotContain(MARKER).doesNotStartWith("200"));
        assertThat(logs.list).isNotEmpty();
        for (ILoggingEvent e : logs.list) {
            String all = e.getFormattedMessage() + " " + Arrays.toString(e.getArgumentArray()) + " " + e.getMDCPropertyMap()
                    + " " + e.getLoggerName() + " " + (e.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(e.getThrowableProxy()));
            assertThat(all).as("log line of " + e.getLoggerName()).doesNotContain(MARKER);
        }
    }
}
