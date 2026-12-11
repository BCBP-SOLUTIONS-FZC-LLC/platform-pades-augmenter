package ae.bcbpsolutions.platform.augmenter.dss;

import eu.europa.esig.dss.model.x509.CertificateToken;
import eu.europa.esig.dss.spi.x509.revocation.crl.CRLSource;
import eu.europa.esig.dss.spi.x509.revocation.crl.CRLToken;
import eu.europa.esig.dss.spi.x509.revocation.ocsp.OCSPSource;
import eu.europa.esig.dss.spi.x509.revocation.ocsp.OCSPToken;
import java.io.ByteArrayInputStream;
import java.security.cert.CertificateFactory;
import java.security.cert.X509CRL;
import java.security.cert.X509CRLEntry;

/** Decorators that feed the current {@link RequestContext} with every token the delegate returns. */
public final class RecordingSources {
    private RecordingSources() {
    }

    public static OCSPSource ocsp(final OCSPSource delegate) {
        return new OCSPSource() {
            private static final long serialVersionUID = 1L;

            @Override
            public OCSPToken getRevocationToken(final CertificateToken cert, final CertificateToken issuer) {
                OCSPToken t = delegate.getRevocationToken(cert, issuer);
                RequestContext c = RequestContext.current();
                if (t != null && c != null) {
                    c.recorder().record(new EvidenceRecorder.Rec("OCSP", cert.getDSSIdAsString(), t.getStatus(), t.getProductionDate()));
                }
                return t;
            }
        };
    }

    public static CRLSource crl(final CRLSource delegate) {
        return new CRLSource() {
            private static final long serialVersionUID = 1L;

            @Override
            public CRLToken getRevocationToken(final CertificateToken cert, final CertificateToken issuer) {
                CRLToken t = delegate.getRevocationToken(cert, issuer);
                RequestContext c = RequestContext.current();
                if (t != null && c != null) {
                    c.recorder().record(new EvidenceRecorder.Rec("CRL", cert.getDSSIdAsString(), t.getStatus(), t.getProductionDate()));
                    // DSS evaluates a shared CRL for one certificate only: read every listed serial ourselves.
                    try {
                        X509CRL crl = (X509CRL) CertificateFactory.getInstance("X.509")
                                .generateCRL(new ByteArrayInputStream(t.getEncoded()));
                        if (crl.getRevokedCertificates() != null) {
                            for (X509CRLEntry e : crl.getRevokedCertificates()) {
                                c.recorder().crlRevoked(CertKey.of(crl, e.getSerialNumber()));
                            }
                        }
                    } catch (java.security.GeneralSecurityException e) {
                        c.pkiReason("pki_invalid_response");
                        throw new eu.europa.esig.dss.model.DSSException("unreadable CRL", e);
                    }
                }
                return t;
            }
        };
    }
}
