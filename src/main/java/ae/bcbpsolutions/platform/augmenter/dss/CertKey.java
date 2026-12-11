package ae.bcbpsolutions.platform.augmenter.dss;

import java.math.BigInteger;
import java.security.cert.X509Certificate;
import java.security.cert.X509CRL;
import javax.security.auth.x500.X500Principal;

/** A certificate is identified by its issuer and serial: a serial alone is only unique per issuer (RFC 5280, 4.1.2.2). */
public record CertKey(String issuer, BigInteger serial) {
    public static CertKey of(final X500Principal issuer, final BigInteger serial) {
        return new CertKey(issuer.getName(X500Principal.CANONICAL), serial);
    }

    public static CertKey of(final X509Certificate c) {
        return of(c.getIssuerX500Principal(), c.getSerialNumber());
    }

    /** The key of an entry of {@code crl}: the CRL's issuer and the entry's serial. */
    public static CertKey of(final X509CRL crl, final BigInteger serial) {
        return of(crl.getIssuerX500Principal(), serial);
    }
}
