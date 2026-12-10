package ae.bcbpsolutions.platform.augmenter.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ae.bcbpsolutions.platform.augmenter.limits.ConcurrencyGate;
import ae.bcbpsolutions.platform.augmenter.observability.AugmentMetrics;
import ae.bcbpsolutions.platform.augmenter.observability.IdentityLogFields;
import ae.bcbpsolutions.platform.augmenter.testsupport.BtFactory;
import ae.bcbpsolutions.platform.augmenter.testsupport.PkiServer;
import ae.bcbpsolutions.platform.augmenter.testsupport.Stack;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** LLD 12.6: the real logback.xml output, from real request flows, against the pinned log-field contract. */
class LogConformanceTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MARKER = "TENDER-SECRET-MARKER-7f3a9c";

    @TempDir
    Path dir;

    @Test
    void everyLogLineHasTheStandardsFieldsAndNoContent() throws Exception {
        JsonNode contract = JSON.readTree(Path.of("src/test/resources/observability/log-fields.json").toFile());
        IdentityLogFields.useEnvironment(Map.of("OBSERVABILITY_DOMAIN", "documents", "APP_ENV", "Dev",
                "OTEL_SERVICE_NAME", "platform-pades-augmenter")::get);
        PrintStream real = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
        try (Stack stack = new Stack(dir)) {
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            ctx.reset();
            JoranConfigurator joran = new JoranConfigurator();
            joran.setContext(ctx);
            joran.doConfigure(Path.of("src/main/resources/logback.xml").toUri().toURL());

            SimpleMeterRegistry reg = new SimpleMeterRegistry();
            ConcurrencyGate gate = new ConcurrencyGate(4, Duration.ofMillis(200));
            MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new ExtendController(stack.service(), gate, new AugmentMetrics(reg, gate), 1 << 22)).build();
            send(mvc, BtFactory.signBT(stack.pki, BtFactory.pdf(MARKER))); // success
            send(mvc, ("%PDF-1.4 " + MARKER).getBytes(StandardCharsets.ISO_8859_1)); // bad_pdf
            stack.server.crl = PkiServer.Crl.REVOKE_SEAL_INT;
            stack.crlCache.clear();
            send(mvc, BtFactory.signBT(stack.pki, BtFactory.pdf(MARKER))); // revoked
            org.slf4j.LoggerFactory.getLogger("test").error("boom", new IllegalStateException("with a stack"));
        } finally {
            System.setOut(real);
            ctx.reset();
            new ch.qos.logback.classic.util.ContextInitializer(ctx).autoConfig();
        }

        List<String> lines = new ArrayList<>();
        for (String l : captured.toString(StandardCharsets.UTF_8).split("\n")) {
            if (!l.isBlank()) {
                lines.add(l);
            }
        }
        assertThat(lines).as("log lines captured").hasSizeGreaterThanOrEqualTo(4);
        for (String line : lines) {
            assertThat(line).doesNotContain(MARKER);
            JsonNode n = JSON.readTree(line);
            for (JsonNode f : contract.get("required")) {
                assertThat(n.has(f.asText())).as("required field %s in %s", f.asText(), line).isTrue();
            }
            List<String> allowed = new ArrayList<>();
            contract.get("required").forEach(f -> allowed.add(f.asText()));
            contract.get("optional").forEach(f -> allowed.add(f.asText()));
            n.fieldNames().forEachRemaining(k -> {
                assertThat(allowed).as("unexpected field %s in %s", k, line).contains(k);
                contract.get("forbidden_substrings_in_keys").forEach(
                        bad -> assertThat(k.toLowerCase(java.util.Locale.ROOT)).doesNotContain(bad.asText()));
            });
            List<String> levels = new ArrayList<>();
            contract.get("levels").forEach(l -> levels.add(l.asText()));
            assertThat(levels).contains(n.get("level").asText());
            Pattern id = Pattern.compile(contract.get("identity_pattern").asText());
            for (String f : List.of("domain", "service", "environment")) {
                assertThat(n.get(f).asText()).matches(id);
            }
            assertThat(n.get("environment").asText()).isEqualTo("dev"); // lowercased like platform-gincommon
        }
        assertThat(lines).anyMatch(l -> l.contains("\"code\":\"revoked\"") && l.contains("\"outcome\":\"failure\""));
        assertThat(lines).anyMatch(l -> l.contains("\"outcome\":\"success\""));
    }

    private static void send(final MockMvc mvc, final byte[] body) throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/v1/extend").contentType("application/pdf").content(body)).andReturn().getResponse();
        assertThat(r.getStatus()).isNotZero();
    }
}
