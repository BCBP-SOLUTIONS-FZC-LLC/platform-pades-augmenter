package ae.bcbpsolutions.platform.augmenter.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

/** Reads PEM certificate bundles. */
public final class PemFiles {
    private PemFiles() {
    }

    /** Parses every certificate in the file; at least one is required. */
    public static List<X509Certificate> certificates(final String variable, final Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            List<X509Certificate> out = new ArrayList<>();
            for (java.security.cert.Certificate c : cf.generateCertificates(in)) {
                out.add((X509Certificate) c);
            }
            if (out.isEmpty()) {
                throw new ConfigException(variable + ": no certificate found in " + file);
            }
            return List.copyOf(out);
        } catch (IOException | CertificateException e) {
            throw new ConfigException(variable + ": cannot read certificates from " + file, e);
        }
    }

    /** True for a self-signed certificate (subject equals issuer and its own key verifies it). */
    public static boolean selfSigned(final X509Certificate c) {
        if (!c.getSubjectX500Principal().equals(c.getIssuerX500Principal())) {
            return false;
        }
        try {
            c.verify(c.getPublicKey());
            return true;
        } catch (java.security.GeneralSecurityException e) {
            return false;
        }
    }
}
