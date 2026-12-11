package ae.bcbpsolutions.platform.augmenter.testsupport;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** A valid environment for the service around a test PKI and its server. */
public final class Env {
    private Env() {
    }

    public static Map<String, String> valid(final Path dir, final TestPki pki, final String pkiPrefix) throws Exception {
        Path roots = Files.writeString(dir.resolve("roots.pem"), TestPki.pem(pki.root.cert()));
        Path inters = Files.writeString(dir.resolve("inters.pem"), TestPki.pem(pki.sealInt.cert(), pki.tsaInt.cert()));
        Path ca = Files.writeString(dir.resolve("pki-ca.pem"), TestPki.pem(pki.root.cert()));
        Map<String, String> m = new HashMap<>();
        m.put("OBSERVABILITY_DOMAIN", "documents");
        m.put("APP_ENV", "Dev");
        m.put("OTEL_SERVICE_NAME", "platform-pades-augmenter");
        m.put("AUGMENTER_TRUST_ROOTS_FILE", roots.toString());
        m.put("AUGMENTER_TRUST_INTERMEDIATES_FILE", inters.toString());
        m.put("AUGMENTER_PKI_CA_FILE", ca.toString());
        m.put("AUGMENTER_PKI_URL_PREFIXES", pkiPrefix);
        m.put("AUGMENTER_PKI_ALLOW_PLAIN_HTTP", "true"); // the test PKI is served over plain http
        // Small, so the memory check passes on any test JVM (the service defaults need a 3 GiB heap).
        m.put("AUGMENTER_MAX_PDF_BYTES", "8388608");
        m.put("AUGMENTER_MAX_CONCURRENT", "4");
        m.put("AUGMENTER_CRL_CACHE_ENTRIES", "4");
        return m;
    }
}
