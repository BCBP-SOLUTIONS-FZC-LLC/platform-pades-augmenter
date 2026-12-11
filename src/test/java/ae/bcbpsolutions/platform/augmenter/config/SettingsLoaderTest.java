package ae.bcbpsolutions.platform.augmenter.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ae.bcbpsolutions.platform.augmenter.testsupport.Env;
import ae.bcbpsolutions.platform.augmenter.testsupport.TestPki;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** LLD 13: every required variable and file is validated; a bad configuration throws before readiness. */
class SettingsLoaderTest {
    @TempDir
    Path dir;
    TestPki pki;
    Map<String, String> env;
    /** Large enough that the memory check does not interfere with the other cases. */
    static final long HEAP = 64L << 30;

    @BeforeEach
    void setUp() throws Exception {
        pki = new TestPki("http://127.0.0.1:1");
        env = Env.valid(dir, pki, "https://openbao.example:8200/v1/pki/");
    }

    private void bad(final String contains) {
        assertThatThrownBy(() -> SettingsLoader.load(env::get, HEAP)).isInstanceOf(ConfigException.class).hasMessageContaining(contains);
    }

    @Test
    void defaultsMatchTheLld() {
        env.remove("AUGMENTER_MAX_PDF_BYTES");
        env.remove("AUGMENTER_MAX_CONCURRENT");
        env.remove("AUGMENTER_CRL_CACHE_ENTRIES");
        Settings s = SettingsLoader.load(env::get, HEAP);
        assertThat(s.port()).isEqualTo(8080);
        assertThat(s.managementPort()).isEqualTo(9090);
        assertThat(s.maxPdfBytes()).isEqualTo(20_971_520L);
        assertThat(s.maxCrlBytes()).isEqualTo(10_485_760L);
        assertThat(s.crlCacheEntries()).isEqualTo(32);
        assertThat(s.maxConcurrent()).isEqualTo(4);
        assertThat(s.queueWait()).isEqualTo(Duration.ofMillis(200));
        assertThat(s.requestDeadline()).isEqualTo(Duration.ofMillis(2500));
        assertThat(s.pkiTimeout()).isEqualTo(Duration.ofMillis(800));
        assertThat(s.environment()).isEqualTo("dev"); // normalised like platform-gincommon
        assertThat(s.httpProxy()).isNull();
    }

    @Test
    void identityUsesTheGincommonVariablesAndPrecedence() {
        env.remove("APP_ENV");
        env.put("ENVIRONMENT", "UAT");
        env.remove("OTEL_SERVICE_NAME");
        env.put("APP_NAME", "svc");
        Settings s = SettingsLoader.load(env::get, HEAP);
        assertThat(s.environment()).isEqualTo("uat");
        assertThat(s.service()).isEqualTo("svc");
        env.remove("APP_NAME");
        bad("service");
        env.put("OTEL_SERVICE_NAME", "x");
        env.remove("OBSERVABILITY_DOMAIN");
        bad("OBSERVABILITY_DOMAIN");
    }

    @Test
    void everyRequiredVariableIsRequired() {
        for (String v : new String[] {"AUGMENTER_TRUST_ROOTS_FILE", "AUGMENTER_TRUST_INTERMEDIATES_FILE", "AUGMENTER_PKI_URL_PREFIXES",
                "AUGMENTER_PKI_CA_FILE"}) {
            String saved = env.remove(v);
            bad(v);
            env.put(v, saved);
        }
    }

    @Test
    void numbersAndDurationsAreChecked() {
        env.put("AUGMENTER_MAX_CONCURRENT", "zero");
        bad("AUGMENTER_MAX_CONCURRENT");
        env.put("AUGMENTER_MAX_CONCURRENT", "0");
        bad("at least 1");
        env.put("AUGMENTER_MAX_CONCURRENT", "4");
        env.put("AUGMENTER_QUEUE_WAIT", "soon");
        bad("AUGMENTER_QUEUE_WAIT");
    }

    @Test
    void deadlineMustBeBelowTheCallersBudget() {
        env.put("AUGMENTER_REQUEST_DEADLINE", "3s");
        bad("AUGMENTER_REQUEST_DEADLINE");
        env.put("AUGMENTER_REQUEST_DEADLINE", "2900ms");
        assertThat(SettingsLoader.load(env::get, HEAP).requestDeadline()).isEqualTo(Duration.ofMillis(2900));
    }

    @Test
    void trustFilesAreChecked() throws Exception {
        Path missing = dir.resolve("nope.pem");
        env.put("AUGMENTER_PKI_CA_FILE", missing.toString());
        bad("AUGMENTER_PKI_CA_FILE");
        env = Env.valid(dir, pki, "https://h/v1/");
        env.put("AUGMENTER_TRUST_ROOTS_FILE", Files.writeString(dir.resolve("empty.pem"), "nothing here").toString());
        bad("AUGMENTER_TRUST_ROOTS_FILE");
        env.put("AUGMENTER_TRUST_ROOTS_FILE", Files.writeString(dir.resolve("r2.pem"), TestPki.pem(pki.sealInt.cert())).toString());
        bad("self-signed CA");
        env = Env.valid(dir, pki, "https://h/v1/");
        env.put("AUGMENTER_TRUST_INTERMEDIATES_FILE", Files.writeString(dir.resolve("i2.pem"), TestPki.pem(pki.root.cert())).toString());
        bad("must not hold a self-signed");
    }

    @Test
    void maxPdfBytesHasACeilingAndErrorsNeverEchoValues() {
        env.put("AUGMENTER_MAX_PDF_BYTES", "1073741825");
        bad("AUGMENTER_MAX_PDF_BYTES must not exceed");
        env.put("AUGMENTER_MAX_PDF_BYTES", "1073741824");
        assertThat(SettingsLoader.load(env::get, HEAP).maxPdfBytes()).isEqualTo(1073741824L);
        env.put("AUGMENTER_MAX_PDF_BYTES", "20971520");
        env.put("AUGMENTER_PKI_URL_PREFIXES", "ftp://secret-host/x");
        assertThatThrownBy(() -> SettingsLoader.load(env::get, HEAP)).hasMessageNotContaining("secret-host");
    }

    @Test
    void urlPrefixesMustBeAbsoluteHttpUrls() {
        for (String p : new String[] {"relative/path", "ftp://h/x", "https://u:p@h/x", "https://h/x?q=1", " , "}) {
            env.put("AUGMENTER_PKI_URL_PREFIXES", p);
            bad("AUGMENTER_PKI_URL_PREFIXES");
        }
        env.put("AUGMENTER_PKI_URL_PREFIXES", "https://a/v1/x/, http://b:8200/y/");
        assertThat(SettingsLoader.load(env::get, HEAP).pkiUrlPrefixes()).containsExactly("https://a/v1/x/", "http://b:8200/y/");
    }

    @Test
    void plainHttpIsRefusedUnlessExplicitlyAllowed() {
        env.remove("AUGMENTER_PKI_ALLOW_PLAIN_HTTP");
        env.put("AUGMENTER_PKI_URL_PREFIXES", "http://b:8200/y/");
        bad("AUGMENTER_PKI_ALLOW_PLAIN_HTTP=true");
        env.put("AUGMENTER_PKI_ALLOW_PLAIN_HTTP", "false");
        bad("not an absolute https URL prefix");
        env.put("AUGMENTER_PKI_URL_PREFIXES", "https://b:8200/y/");
        assertThat(SettingsLoader.load(env::get, HEAP).pkiUrlPrefixes()).containsExactly("https://b:8200/y/");
        env.put("AUGMENTER_PKI_ALLOW_PLAIN_HTTP", "maybe");
        bad("AUGMENTER_PKI_ALLOW_PLAIN_HTTP must be true or false");
    }

    @Test
    void theWorstCaseMustFitTheHeap() {
        env.put("AUGMENTER_MAX_PDF_BYTES", "20971520");   // 20 MiB x 5 x 8 = 800 MiB, plus 32 x 10 MiB of CRLs = 1120 MiB
        env.put("AUGMENTER_MAX_CONCURRENT", "8");
        env.remove("AUGMENTER_CRL_CACHE_ENTRIES");
        assertThat(SettingsLoader.load(env::get, 1120L << 20)).isNotNull();
        assertThatThrownBy(() -> SettingsLoader.load(env::get, (1120L << 20) - 1)).isInstanceOf(ConfigException.class)
                .hasMessageContaining("AUGMENTER_MAX_PDF_BYTES").hasMessageContaining("1120 MiB").hasMessageContaining("raise -Xmx");
        // The defaults (20 MiB, 4 slots, 32 CRLs) need 720 MiB: they start on the image's 2 GiB heap.
        env.remove("AUGMENTER_MAX_PDF_BYTES");
        env.remove("AUGMENTER_MAX_CONCURRENT");
        assertThat(SettingsLoader.load(env::get, 2048L << 20)).isNotNull();
        assertThatThrownBy(() -> SettingsLoader.load(env::get, 719L << 20)).isInstanceOf(ConfigException.class);
    }
}
