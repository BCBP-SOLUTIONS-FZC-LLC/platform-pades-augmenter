package ae.bcbpsolutions.platform.augmenter.testsupport;

import ae.bcbpsolutions.platform.augmenter.config.Settings;
import ae.bcbpsolutions.platform.augmenter.config.SettingsLoader;
import ae.bcbpsolutions.platform.augmenter.dss.DssExtender;
import ae.bcbpsolutions.platform.augmenter.dss.DssServiceFactory;
import ae.bcbpsolutions.platform.augmenter.dss.Extender;
import ae.bcbpsolutions.platform.augmenter.extend.ExtendService;
import ae.bcbpsolutions.platform.augmenter.extend.ShapeChecker;
import ae.bcbpsolutions.platform.augmenter.observability.PkiMetrics;
import ae.bcbpsolutions.platform.augmenter.pki.AllowlistDataLoader;
import ae.bcbpsolutions.platform.augmenter.pki.CrlCache;
import ae.bcbpsolutions.platform.augmenter.pki.PkiHttp;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.UnaryOperator;

/** The real service stack (config, loader, DSS, extend) around a fault-injecting test PKI over plain http. */
public final class Stack implements AutoCloseable {
    public final TestPki pki;
    public final PkiServer server;
    public final Settings settings;
    public final AllowlistDataLoader loader;
    public final CrlCache crlCache;
    public final ExecutorService executor = Executors.newCachedThreadPool();
    private final Extender dss;

    public Stack(final Path dir) throws Exception {
        this(dir, m -> m, null);
    }

    public Stack(final Path dir, final UnaryOperator<Map<String, String>> tweak, final String prefixOverride) throws Exception {
        this(dir, tweak, prefixOverride, false);
    }

    /** The PKI served over TLS by a separate server CA that only AUGMENTER_PKI_CA_FILE trusts (LLD 6.3). */
    public static Stack tls(final Path dir) throws Exception {
        return tls(dir, m -> m);
    }

    public static Stack tls(final Path dir, final UnaryOperator<Map<String, String>> tweak) throws Exception {
        return new Stack(dir, tweak, null, true);
    }

    private Stack(final Path dir, final UnaryOperator<Map<String, String>> tweak, final String prefixOverride, final boolean tls)
            throws Exception {
        int port = PkiServer.freePort();
        String base = (tls ? "https" : "http") + "://127.0.0.1:" + port;
        pki = new TestPki(base);
        javax.net.ssl.SSLContext ctx = null;
        java.nio.file.Path serverCaPem = null;
        if (tls) {
            TestPki.Ident serverCa = new TestPki("http://unused").root;
            TestPki.Ident srv = TestPki.tlsServer(serverCa);
            java.security.KeyStore ks = java.security.KeyStore.getInstance("PKCS12");
            ks.load(null, null);
            ks.setKeyEntry("k", srv.key().getPrivate(), "pw".toCharArray(), new java.security.cert.Certificate[] {srv.cert()});
            javax.net.ssl.KeyManagerFactory kmf = javax.net.ssl.KeyManagerFactory.getInstance("SunX509");
            kmf.init(ks, "pw".toCharArray());
            ctx = javax.net.ssl.SSLContext.getInstance("TLS");
            ctx.init(kmf.getKeyManagers(), null, null);
            serverCaPem = java.nio.file.Files.writeString(dir.resolve("server-ca.pem"), TestPki.pem(serverCa.cert()));
        }
        server = new PkiServer(pki, port, ctx);
        Map<String, String> env = Env.valid(dir, pki, prefixOverride == null ? base + "/" : prefixOverride);
        if (serverCaPem != null) {
            env.put("AUGMENTER_PKI_CA_FILE", serverCaPem.toString());
        }
        env = tweak.apply(env);
        settings = SettingsLoader.load(env::get);
        PkiMetrics metrics = new PkiMetrics(new SimpleMeterRegistry());
        crlCache = new CrlCache(settings.crlCacheEntries(), System::currentTimeMillis, metrics);
        loader = new AllowlistDataLoader(settings.pkiUrlPrefixes(), PkiHttp.client(settings.pkiCaFile(), null), settings.pkiTimeout(),
                settings.maxCrlBytes(), crlCache, metrics);
        dss = new DssExtender(DssServiceFactory.create(settings, loader));
    }

    public ExtendService service() {
        return service(dss);
    }

    /** A generous deadline: cold JIT and class loading can exceed the production 2.5 s on a loaded CI host. */
    public ExtendService service(final Extender e) {
        return service(e, java.time.Duration.ofSeconds(30));
    }

    public ExtendService service(final Extender e, final java.time.Duration deadline) {
        return new ExtendService(new ShapeChecker(
                ae.bcbpsolutions.platform.augmenter.config.PemFiles.certificates("AUGMENTER_TRUST_ROOTS_FILE", settings.trustRootsFile()),
                ae.bcbpsolutions.platform.augmenter.config.PemFiles.certificates("AUGMENTER_TRUST_INTERMEDIATES_FILE",
                        settings.trustIntermediatesFile())), e, executor, deadline);
    }

    public Extender dss() {
        return dss;
    }

    @Override
    public void close() {
        server.stop();
        executor.shutdownNow();
    }
}
