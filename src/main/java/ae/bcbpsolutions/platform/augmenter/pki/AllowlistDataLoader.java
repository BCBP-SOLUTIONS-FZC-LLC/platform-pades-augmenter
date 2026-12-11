package ae.bcbpsolutions.platform.augmenter.pki;

import ae.bcbpsolutions.platform.augmenter.observability.Spans;
import eu.europa.esig.dss.spi.client.http.DataLoader;
import io.opentelemetry.api.trace.Span;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import ae.bcbpsolutions.platform.augmenter.limits.RequestBudget;
import java.util.List;
import java.util.Locale;
import javax.net.ssl.SSLException;

/**
 * The only network access of EU DSS (LLD 6.3). Refuses any URL outside the configured prefixes, refuses redirects,
 * applies timeouts, one retry on a connection error or 5xx, and response size caps. {@link #get(String)} is used by
 * the CRL source and goes through the {@link CrlCache}; {@link #post(String, byte[])} is the OCSP path and is never cached.
 */
public final class AllowlistDataLoader implements DataLoader {
    private static final long serialVersionUID = 1L;
    static final long MAX_OCSP_BYTES = 64L * 1024;

    private final transient List<String> prefixes;
    private final transient HttpClient http;
    /** Below this a request cannot finish; the fetch fails at once instead of timing out. */
    private static final Duration MIN_ATTEMPT = Duration.ofMillis(50);

    private final transient Duration readTimeout;
    private final transient long maxCrlBytes;
    private final transient CrlCache crlCache;
    private final transient PkiObserver observer;

    public AllowlistDataLoader(final List<String> prefixes, final HttpClient http, final Duration readTimeout,
            final long maxCrlBytes, final CrlCache crlCache, final PkiObserver observer) {
        this.prefixes = List.copyOf(prefixes);
        this.http = http;
        this.readTimeout = readTimeout;
        this.maxCrlBytes = maxCrlBytes;
        this.crlCache = crlCache;
        this.observer = observer;
    }

    /** Scheme, host, port and path prefix must all match; user info, query, fragment and dot segments are refused. */
    public boolean allowed(final String url) {
        URI u;
        try {
            u = URI.create(url);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (u.getHost() == null || u.getUserInfo() != null || u.getRawFragment() != null || u.getScheme() == null) {
            return false;
        }
        String path = u.getRawPath() == null ? "" : u.getRawPath();
        if (path.contains("/../") || path.endsWith("/..") || path.contains("/./") || path.contains("%2e") || path.contains("%2E")
                || path.contains("%2f") || path.contains("%2F")) {
            return false;
        }
        for (String p : prefixes) {
            URI pu = URI.create(p);
            String pp = pu.getRawPath() == null ? "" : pu.getRawPath();
            if (pu.getScheme().equalsIgnoreCase(u.getScheme()) && pu.getHost().equalsIgnoreCase(u.getHost())
                    && port(pu) == port(u) && path.startsWith(pp)
                    && (pp.endsWith("/") || path.length() == pp.length() || path.charAt(pp.length()) == '/')) {
                return true;
            }
        }
        return false;
    }

    private static int port(final URI u) {
        if (u.getPort() >= 0) {
            return u.getPort();
        }
        return "https".equals(u.getScheme().toLowerCase(Locale.ROOT)) ? 443 : 80;
    }

    @Override
    public byte[] get(final String url) {
        check(url, "crl");
        return crlCache.get(url, () -> fetch("crl", "get", url, null, maxCrlBytes));
    }

    @Override
    public DataAndUrl get(final List<String> urlStrings) {
        PkiFetchException last = null;
        for (String url : urlStrings) {
            try {
                return new DataAndUrl(url, get(url));
            } catch (PkiFetchException e) {
                last = e;
            }
        }
        throw last != null ? last : new PkiFetchException(PkiReason.PKI_UNREACHABLE, "no URL", null);
    }

    @Override
    public byte[] post(final String url, final byte[] content) {
        check(url, "ocsp");
        return fetch("ocsp", "post", url, content, MAX_OCSP_BYTES);
    }

    @Override
    public void setContentType(final String contentType) {
        // fixed per call: OCSP requests are application/ocsp-request
    }

    private void check(final String url, final String dependency) {
        if (!allowed(url)) {
            observer.failure(PkiReason.URL_NOT_ALLOWED);
            observer.call(dependency, "refused", "error", 0);
            throw new PkiFetchException(PkiReason.URL_NOT_ALLOWED, "PKI URL not under an allowed prefix", null);
        }
    }

    private byte[] fetch(final String dependency, final String operation, final String url, final byte[] body, final long cap) {
        Span span = Spans.start("ocsp".equals(dependency) ? Spans.OCSP : Spans.CRL);
        try {
            byte[] out = fetchWithRetry(dependency, operation, url, body, cap);
            Spans.result(span, true, null, null);
            return out;
        } catch (PkiFetchException e) {
            Spans.result(span, false, "evidence_unavailable", e.reason().label());
            throw e;
        } finally {
            span.end();
        }
    }

    private byte[] fetchWithRetry(final String dependency, final String operation, final String url, final byte[] body,
            final long cap) {
        long t0 = System.nanoTime();
        PkiFetchException failure = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            // The request's time is shared by every fetch of one extension: no attempt may start, or last, past it.
            Duration left = RequestBudget.remaining();
            if (left != null && left.compareTo(MIN_ATTEMPT) < 0) {
                failure = new PkiFetchException(PkiReason.PKI_UNREACHABLE, "no time left in the request budget", null);
                break;
            }
            Duration timeout = left != null && left.compareTo(readTimeout) < 0 ? left : readTimeout;
            try {
                byte[] out = once(url, body, cap, timeout);
                observer.call(dependency, operation, "success", System.nanoTime() - t0);
                return out;
            } catch (Retryable r) {
                failure = r.failure;
            } catch (PkiFetchException e) {
                failure = e;
                break;
            }
        }
        observer.failure(failure.reason());
        observer.call(dependency, operation, "error", System.nanoTime() - t0);
        throw failure;
    }

    /** Marks a failure worth one retry (connection error or 5xx). */
    private static final class Retryable extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient PkiFetchException failure;

        Retryable(final PkiFetchException f) {
            super(null, null, false, false);
            this.failure = f;
        }
    }

    private byte[] once(final String url, final byte[] body, final long cap, final Duration timeout) {
        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url)).timeout(timeout);
        if (body == null) {
            rb.GET();
        } else {
            rb.header("Content-Type", "application/ocsp-request").header("Accept", "application/ocsp-response")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        }
        try {
            HttpResponse<InputStream> r = http.send(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = r.body()) {
                int s = r.statusCode();
                if (s >= 500) {
                    throw new Retryable(new PkiFetchException(PkiReason.PKI_UNREACHABLE, "PKI answered " + s, null));
                }
                if (s != 200) { // includes 3xx: redirects are refused, 4xx is not retried
                    throw new PkiFetchException(PkiReason.PKI_INVALID_RESPONSE, "PKI answered " + s, null);
                }
                return bounded(in, cap);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PkiFetchException(PkiReason.PKI_UNREACHABLE, "interrupted", e);
        } catch (SSLException e) {
            throw new PkiFetchException(PkiReason.PKI_TLS, "PKI TLS failure", e);
        } catch (IOException e) {
            Throwable c = e;
            while (c != null) {
                if (c instanceof SSLException) {
                    throw new PkiFetchException(PkiReason.PKI_TLS, "PKI TLS failure", e);
                }
                c = c.getCause();
            }
            throw new Retryable(new PkiFetchException(PkiReason.PKI_UNREACHABLE, "PKI unreachable", e));
        }
    }

    private static byte[] bounded(final InputStream in, final long cap) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > cap) {
                throw new PkiFetchException(PkiReason.PKI_INVALID_RESPONSE, "PKI response over the size cap", null);
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}
