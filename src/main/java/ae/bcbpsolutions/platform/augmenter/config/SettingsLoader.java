package ae.bcbpsolutions.platform.augmenter.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.springframework.boot.convert.DurationStyle;

/**
 * Reads and validates LLD 13 settings. Any problem throws {@link ConfigException} so the pod stops before
 * readiness. No network connection is made here.
 */
public final class SettingsLoader {
    /** Heap a request needs, as a multiple of its PDF: the input, the parsed document and the output, with their copies. */
    static final int HEAP_PER_PDF_FACTOR = 5;

    private final Function<String, String> env;
    private final long heapBytes;

    private SettingsLoader(final Function<String, String> env, final long heapBytes) {
        this.env = env;
        this.heapBytes = heapBytes;
    }

    /** Loads the settings and checks them against this JVM's maximum heap. */
    public static Settings load(final Function<String, String> env) {
        return load(env, Runtime.getRuntime().maxMemory());
    }

    /** @param heapBytes the maximum heap the settings must fit in (the JVM's, in production) */
    public static Settings load(final Function<String, String> env, final long heapBytes) {
        return new SettingsLoader(env, heapBytes).build();
    }

    private String raw(final String name) {
        String v = env.apply(name);
        return v == null || v.isBlank() ? null : v.trim();
    }

    private String required(final String name) {
        String v = raw(name);
        if (v == null) {
            throw new ConfigException(name + " is required");
        }
        return v;
    }

    private String first(final String label, final String... names) {
        for (String n : names) {
            String v = raw(n);
            if (v != null) {
                return v;
            }
        }
        throw new ConfigException(label + " is required (one of " + String.join(", ", names) + ")");
    }

    private long num(final String name, final long def, final long min) {
        String v = raw(name);
        long n;
        try {
            n = v == null ? def : Long.parseLong(v);
        } catch (NumberFormatException e) {
            throw new ConfigException(name + " must be an integer");
        }
        if (n < min) {
            throw new ConfigException(name + " must be at least " + min);
        }
        return n;
    }

    private Duration dur(final String name, final String def) {
        String v = raw(name);
        try {
            return DurationStyle.detectAndParse(v == null ? def : v);
        } catch (IllegalArgumentException e) {
            throw new ConfigException(name + " must be a duration such as 800ms");
        }
    }

    private Path file(final String name) {
        Path p = Path.of(required(name));
        if (!Files.isRegularFile(p) || !Files.isReadable(p)) {
            throw new ConfigException(name + ": file not readable: " + p);
        }
        return p;
    }

    private Settings build() {
        // Identity: same variables and precedence as platform-gincommon (LLD 12.1).
        String domain = required("OBSERVABILITY_DOMAIN");
        String environment = first("environment", "APP_ENV", "ENVIRONMENT").toLowerCase(java.util.Locale.ROOT);
        String service = first("service", "OTEL_SERVICE_NAME", "APP_NAME");

        Path roots = file("AUGMENTER_TRUST_ROOTS_FILE");
        Path inters = file("AUGMENTER_TRUST_INTERMEDIATES_FILE");
        Path ca = file("AUGMENTER_PKI_CA_FILE");
        List<X509Certificate> rootCerts = PemFiles.certificates("AUGMENTER_TRUST_ROOTS_FILE", roots);
        for (X509Certificate c : rootCerts) {
            if (!PemFiles.selfSigned(c) || c.getBasicConstraints() < 0) {
                throw new ConfigException("AUGMENTER_TRUST_ROOTS_FILE must hold only self-signed CA certificates");
            }
        }
        for (X509Certificate c : PemFiles.certificates("AUGMENTER_TRUST_INTERMEDIATES_FILE", inters)) {
            if (PemFiles.selfSigned(c)) {
                throw new ConfigException("AUGMENTER_TRUST_INTERMEDIATES_FILE must not hold a self-signed certificate");
            }
        }
        PemFiles.certificates("AUGMENTER_PKI_CA_FILE", ca);

        List<String> prefixes = new ArrayList<>();
        for (String p : required("AUGMENTER_PKI_URL_PREFIXES").split(",")) {
            String t = p.trim();
            if (!t.isEmpty()) {
                prefixes.add(checkPrefix(t, allowPlainHttp()));
            }
        }
        if (prefixes.isEmpty()) {
            throw new ConfigException("AUGMENTER_PKI_URL_PREFIXES is required");
        }

        Duration deadline = dur("AUGMENTER_REQUEST_DEADLINE", "2500ms");
        if (deadline.compareTo(Settings.CALLER_BUDGET) >= 0 || deadline.isNegative() || deadline.isZero()) {
            throw new ConfigException("AUGMENTER_REQUEST_DEADLINE must be positive and below the caller's 3s budget");
        }
        Settings settings = new Settings(domain, service, environment,
                (int) num("AUGMENTER_PORT", 8080, 0), (int) num("AUGMENTER_MANAGEMENT_PORT", 9090, 0),
                roots, inters, List.copyOf(prefixes), ca,
                dur("AUGMENTER_PKI_TIMEOUT", "800ms"),
                maxPdf(),
                num("AUGMENTER_MAX_CRL_BYTES", 10L * 1024 * 1024, 1),
                (int) num("AUGMENTER_CRL_CACHE_ENTRIES", 32, 1),
                (int) num("AUGMENTER_MAX_CONCURRENT", 4, 1),
                dur("AUGMENTER_QUEUE_WAIT", "200ms"), deadline, raw("AUGMENTER_HTTP_PROXY"));
        checkHeap(settings);
        return settings;
    }

    /**
     * Fails fast when the worst case cannot fit: every slot holding a maximum-size PDF (about five times its size) plus a full
     * CRL cache. An out-of-memory exit under load is worse than a refusal to start, and the heap dump is disabled by design.
     */
    private void checkHeap(final Settings s) {
        long perRequest = Math.multiplyExact(s.maxPdfBytes(), (long) HEAP_PER_PDF_FACTOR);
        long worst = Math.addExact(Math.multiplyExact(perRequest, (long) s.maxConcurrent()),
                Math.multiplyExact(s.maxCrlBytes(), (long) s.crlCacheEntries()));
        if (worst > heapBytes) {
            throw new ConfigException("AUGMENTER_MAX_PDF_BYTES, AUGMENTER_MAX_CONCURRENT, AUGMENTER_MAX_CRL_BYTES and "
                    + "AUGMENTER_CRL_CACHE_ENTRIES need up to " + (worst >> 20) + " MiB of heap (max PDF x " + HEAP_PER_PDF_FACTOR
                    + " x concurrent requests, plus the CRL cache) but the JVM has " + (heapBytes >> 20)
                    + " MiB: lower one of them or raise -Xmx and the memory limit");
        }
    }

    /** Upper bound: a body is held in one byte[] (an int index) and each request needs about five times its size in heap. */
    private static final long MAX_PDF_CEILING = 1024L * 1024 * 1024;

    private long maxPdf() {
        long v = num("AUGMENTER_MAX_PDF_BYTES", 20L * 1024 * 1024, 1);
        if (v > MAX_PDF_CEILING) {
            throw new ConfigException("AUGMENTER_MAX_PDF_BYTES must not exceed 1073741824 (1 GiB)");
        }
        return v;
    }

    /** Local stacks and tests only: the production PKI is reached over TLS pinned to AUGMENTER_PKI_CA_FILE. Default: refused. */
    private boolean allowPlainHttp() {
        String v = raw("AUGMENTER_PKI_ALLOW_PLAIN_HTTP");
        if (v == null || "false".equalsIgnoreCase(v)) {
            return false;
        }
        if ("true".equalsIgnoreCase(v)) {
            return true;
        }
        throw new ConfigException("AUGMENTER_PKI_ALLOW_PLAIN_HTTP must be true or false");
    }

    private static String checkPrefix(final String p, final boolean allowPlainHttp) {
        try {
            java.net.URI u = java.net.URI.create(p);
            if (!u.isAbsolute() || u.getHost() == null || u.getUserInfo() != null || u.getRawQuery() != null
                    || u.getRawFragment() != null || (!"https".equals(u.getScheme()) && !(allowPlainHttp && "http".equals(u.getScheme())))) {
                throw new IllegalArgumentException();
            }
            return p;
        } catch (IllegalArgumentException e) {
            throw new ConfigException("AUGMENTER_PKI_URL_PREFIXES: not an absolute https URL prefix"
                    + " (plain http needs AUGMENTER_PKI_ALLOW_PLAIN_HTTP=true, for local stacks and tests only)");
        }
    }
}
