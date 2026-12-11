package ae.bcbpsolutions.platform.augmenter.pki;

import ae.bcbpsolutions.platform.augmenter.config.PemFiles;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.List;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/** Builds the PKI HTTP client: trusts only AUGMENTER_PKI_CA_FILE (no system store), never follows redirects (LLD 6.3). */
public final class PkiHttp {
    private PkiHttp() {
    }

    public static HttpClient client(final Path caFile, final String proxy) {
        try {
            List<X509Certificate> cas = PemFiles.certificates("AUGMENTER_PKI_CA_FILE", caFile);
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            int i = 0;
            for (X509Certificate c : cas) {
                ks.setCertificateEntry("pki-ca-" + i++, c);
            }
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ks);
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, tmf.getTrustManagers(), null);
            HttpClient.Builder b = HttpClient.newBuilder()
                    .sslContext(ctx)
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofMillis(500));
            if (proxy != null) {
                URI p = URI.create(proxy.contains("://") ? proxy : "http://" + proxy);
                b.proxy(ProxySelector.of(new InetSocketAddress(p.getHost(), p.getPort() < 0 ? 3128 : p.getPort())));
            } else {
                b.proxy(HttpClient.Builder.NO_PROXY);
            }
            return b.build();
        } catch (GeneralSecurityException | java.io.IOException e) {
            throw new ae.bcbpsolutions.platform.augmenter.config.ConfigException("cannot build the PKI TLS context", e);
        }
    }
}
