package ae.bcbpsolutions.platform.augmenter.pki;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import ae.bcbpsolutions.platform.augmenter.testsupport.TestPki;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** LLD 6.3: allowlist, no redirects, caps, one retry. */
class AllowlistDataLoaderTest {
    @TempDir
    Path dir;
    HttpServer server;
    String base;
    AllowlistDataLoader loader;
    final AtomicInteger hits = new AtomicInteger();
    final AtomicInteger failFirst = new AtomicInteger();
    final List<String> failures = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/pki/ok", x -> {
            hits.incrementAndGet();
            x.getRequestBody().readAllBytes();
            byte[] b = "hello".getBytes();
            x.sendResponseHeaders(200, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        server.createContext("/pki/redirect", x -> {
            hits.incrementAndGet();
            x.getResponseHeaders().set("Location", "http://127.0.0.1:1/elsewhere");
            x.sendResponseHeaders(302, -1);
            x.close();
        });
        server.createContext("/pki/flaky", x -> {
            hits.incrementAndGet();
            if (failFirst.getAndDecrement() > 0) {
                x.sendResponseHeaders(503, -1);
            } else {
                x.sendResponseHeaders(200, 2);
                x.getResponseBody().write("ok".getBytes());
            }
            x.close();
        });
        server.createContext("/pki/notfound", x -> {
            hits.incrementAndGet();
            x.sendResponseHeaders(404, -1);
            x.close();
        });
        server.createContext("/pki/big", x -> {
            hits.incrementAndGet();
            byte[] b = new byte[200_000];
            x.sendResponseHeaders(200, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        TestPki pki = new TestPki(base);
        Path ca = Files.writeString(dir.resolve("ca.pem"), TestPki.pem(pki.root.cert()));
        PkiObserver obs = new PkiObserver() {
            @Override
            public void call(final String d, final String o, final String out, final long n) {
            }

            @Override
            public void failure(final PkiReason r) {
                failures.add(r.label());
            }
        };
        loader = new AllowlistDataLoader(List.of(base + "/pki/", "https://openbao.example:8200/v1/pki-int"),
                PkiHttp.client(ca, null), Duration.ofMillis(800), 100_000, new CrlCache(4, System::currentTimeMillis, obs), obs);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void allowsOnlyUrlsUnderAPrefix() {
        assertThat(loader.allowed(base + "/pki/ok")).isTrue();
        assertThat(loader.allowed("https://openbao.example:8200/v1/pki-int/ocsp")).isTrue();
        assertThat(loader.allowed("https://openbao.example/v1/pki-int/ocsp")).isFalse(); // other port
        assertThat(loader.allowed("http://openbao.example:8200/v1/pki-int/ocsp")).isFalse(); // other scheme
        assertThat(loader.allowed("https://evil.example:8200/v1/pki-int/ocsp")).isFalse(); // other host
        assertThat(loader.allowed("https://openbao.example:8200/v1/pki-int2/ocsp")).isFalse(); // not on a segment boundary
        assertThat(loader.allowed("https://openbao.example:8200/v1/pki-int/../other")).isFalse();
        assertThat(loader.allowed("https://openbao.example:8200/v1/pki-int/%2e%2e/x")).isFalse();
        assertThat(loader.allowed("https://u:p@openbao.example:8200/v1/pki-int/x")).isFalse();
        assertThat(loader.allowed("https://openbao.example:8200/v1/pki-int/x#frag")).isFalse();
        assertThat(loader.allowed("not a url")).isFalse();
        assertThat(loader.allowed("file:///etc/passwd")).isFalse();
    }

    @Test
    void refusedUrlsNeverReachTheNetwork() {
        assertThatThrownBy(() -> loader.post("http://127.0.0.1:" + server.getAddress().getPort() + "/other", new byte[0]))
                .isInstanceOfSatisfying(PkiFetchException.class, e -> assertThat(e.reason()).isEqualTo(PkiReason.URL_NOT_ALLOWED));
        assertThat(hits).hasValue(0);
        assertThat(failures).containsExactly("url_not_allowed");
    }

    @Test
    void fetchesGetAndPost() {
        assertThat(loader.get(base + "/pki/ok")).isEqualTo("hello".getBytes());
        assertThat(loader.post(base + "/pki/ok", new byte[] {1})).isEqualTo("hello".getBytes());
        assertThat(loader.get(List.of(base + "/other", base + "/pki/ok")).getData()).isEqualTo("hello".getBytes());
        loader.setContentType("ignored");
    }

    @Test
    void redirectsAreRefusedAndNotFollowed() {
        assertThatThrownBy(() -> loader.post(base + "/pki/redirect", new byte[0]))
                .isInstanceOfSatisfying(PkiFetchException.class, e -> assertThat(e.reason()).isEqualTo(PkiReason.PKI_INVALID_RESPONSE));
        assertThat(hits).hasValue(1);
    }

    @Test
    void retriesOnceOnA5xxThenSucceeds() {
        failFirst.set(1);
        assertThat(loader.post(base + "/pki/flaky", new byte[0])).isEqualTo("ok".getBytes());
        assertThat(hits).hasValue(2);
    }

    @Test
    void givesUpAfterOneRetry() {
        failFirst.set(5);
        assertThatThrownBy(() -> loader.post(base + "/pki/flaky", new byte[0]))
                .isInstanceOfSatisfying(PkiFetchException.class, e -> assertThat(e.reason()).isEqualTo(PkiReason.PKI_UNREACHABLE));
        assertThat(hits).hasValue(2);
    }

    @Test
    void doesNotRetryA4xx() {
        assertThatThrownBy(() -> loader.post(base + "/pki/notfound", new byte[0])).isInstanceOf(PkiFetchException.class);
        assertThat(hits).hasValue(1);
    }

    @Test
    void enforcesResponseSizeCaps() {
        assertThatThrownBy(() -> loader.post(base + "/pki/big", new byte[0])) // OCSP cap is 64 KiB
                .isInstanceOfSatisfying(PkiFetchException.class, e -> assertThat(e.reason()).isEqualTo(PkiReason.PKI_INVALID_RESPONSE));
        assertThatThrownBy(() -> loader.get(base + "/pki/big")) // CRL cap in this test is 100 000 bytes
                .isInstanceOfSatisfying(PkiFetchException.class, e -> assertThat(e.reason()).isEqualTo(PkiReason.PKI_INVALID_RESPONSE));
    }

    @Test
    void anExpiredBudgetFailsAtOnceWithoutAnyRequest() {
        ae.bcbpsolutions.platform.augmenter.limits.RequestBudget.start(Duration.ofMillis(100)); // the margin leaves nothing
        try {
            long t0 = System.nanoTime();
            assertThatThrownBy(() -> loader.get(base + "/pki/ok"))
                    .isInstanceOfSatisfying(PkiFetchException.class, e -> assertThat(e.reason()).isEqualTo(PkiReason.PKI_UNREACHABLE));
            assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofMillis(50));
            assertThat(failures).containsExactly("pki_unreachable");
        } finally {
            ae.bcbpsolutions.platform.augmenter.limits.RequestBudget.clear();
        }
    }

    @Test
    void theAttemptTimeoutIsCappedByTheBudgetAndThereIsNoRetryPastIt() throws Exception {
        // A server that never answers, a read timeout of 800 ms and a budget of 450 ms (350 ms after the margin): one capped attempt.
        com.sun.net.httpserver.HttpServer hang = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        hang.createContext("/", x -> {
            try {
                release.await();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            x.close();
        });
        hang.start();
        ae.bcbpsolutions.platform.augmenter.limits.RequestBudget.start(Duration.ofMillis(450));
        try {
            String url = "http://127.0.0.1:" + hang.getAddress().getPort() + "/x";
            TestPki pki = new TestPki("http://x");
            Path ca = Files.writeString(dir.resolve("ca5.pem"), TestPki.pem(pki.root.cert()));
            AllowlistDataLoader l = new AllowlistDataLoader(List.of(url), PkiHttp.client(ca, null), Duration.ofMillis(800), 1000,
                    new CrlCache(1, System::currentTimeMillis, PkiObserver.NONE), PkiObserver.NONE);
            long t0 = System.nanoTime();
            assertThatThrownBy(() -> l.post(url, new byte[0])).isInstanceOf(PkiFetchException.class);
            // Without the budget this is 2 x 800 ms. With it: the one attempt ends at about 350 ms and no retry starts.
            assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofMillis(700));
        } finally {
            ae.bcbpsolutions.platform.augmenter.limits.RequestBudget.clear();
            release.countDown();
            hang.stop(0);
        }
    }

    @Test
    void unreachableHostIsPkiUnreachable() throws Exception {
        TestPki pki = new TestPki("http://x");
        Path ca = Files.writeString(dir.resolve("ca2.pem"), TestPki.pem(pki.root.cert()));
        AllowlistDataLoader l = new AllowlistDataLoader(List.of("http://127.0.0.1:1/"), PkiHttp.client(ca, null),
                Duration.ofMillis(300), 1000, new CrlCache(1, System::currentTimeMillis, PkiObserver.NONE), PkiObserver.NONE);
        assertThatThrownBy(() -> l.post("http://127.0.0.1:1/x", new byte[0]))
                .isInstanceOfSatisfying(PkiFetchException.class, e -> assertThat(e.reason()).isEqualTo(PkiReason.PKI_UNREACHABLE));
    }

    @Test
    void untrustedServerCertificateIsPkiTls() throws Exception {
        com.sun.net.httpserver.HttpsServer https = com.sun.net.httpserver.HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        TestPki other = new TestPki("http://x");
        java.security.KeyStore ks = java.security.KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        ks.setKeyEntry("k", other.sealLeaf.key().getPrivate(), "pw".toCharArray(),
                new java.security.cert.Certificate[] {other.sealLeaf.cert(), other.sealInt.cert()});
        javax.net.ssl.KeyManagerFactory kmf = javax.net.ssl.KeyManagerFactory.getInstance("SunX509");
        kmf.init(ks, "pw".toCharArray());
        javax.net.ssl.SSLContext ctx = javax.net.ssl.SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        https.setHttpsConfigurator(new com.sun.net.httpserver.HttpsConfigurator(ctx));
        https.createContext("/", x -> {
            x.sendResponseHeaders(200, -1);
            x.close();
        });
        https.start();
        try {
            String url = "https://127.0.0.1:" + https.getAddress().getPort() + "/x";
            TestPki mine = new TestPki("http://x"); // a CA file that does not contain the server's issuer
            Path ca = Files.writeString(dir.resolve("ca3.pem"), TestPki.pem(mine.root.cert()));
            AllowlistDataLoader l = new AllowlistDataLoader(List.of("https://127.0.0.1:" + https.getAddress().getPort() + "/"),
                    PkiHttp.client(ca, null), Duration.ofMillis(800), 1000, new CrlCache(1, System::currentTimeMillis, PkiObserver.NONE),
                    PkiObserver.NONE);
            assertThatThrownBy(() -> l.post(url, new byte[0]))
                    .isInstanceOfSatisfying(PkiFetchException.class, e -> assertThat(e.reason()).isEqualTo(PkiReason.PKI_TLS));
        } finally {
            https.stop(0);
        }
    }

    @Test
    void clientNeverFollowsRedirectsByConstruction() throws Exception {
        TestPki pki = new TestPki("http://x");
        Path ca = Files.writeString(dir.resolve("ca4.pem"), TestPki.pem(pki.root.cert()));
        assertThat(PkiHttp.client(ca, null).followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
        assertThat(PkiHttp.client(ca, "proxy.example:3128").proxy()).isPresent();
    }
}
