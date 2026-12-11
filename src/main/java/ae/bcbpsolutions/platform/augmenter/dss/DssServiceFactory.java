package ae.bcbpsolutions.platform.augmenter.dss;

import ae.bcbpsolutions.platform.augmenter.config.PemFiles;
import ae.bcbpsolutions.platform.augmenter.config.Settings;
import eu.europa.esig.dss.alert.SilentOnStatusAlert;
import eu.europa.esig.dss.model.DSSException;
import eu.europa.esig.dss.model.x509.CertificateToken;
import eu.europa.esig.dss.pades.signature.PAdESService;
import eu.europa.esig.dss.pdf.pdfbox.PdfBoxDefaultObjectFactory;
import eu.europa.esig.dss.service.crl.OnlineCRLSource;
import eu.europa.esig.dss.service.ocsp.OnlineOCSPSource;
import eu.europa.esig.dss.spi.client.http.DataLoader;
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier;
import eu.europa.esig.dss.spi.x509.CommonCertificateSource;
import eu.europa.esig.dss.spi.x509.CommonTrustedCertificateSource;
import eu.europa.esig.dss.spi.x509.tsp.TSPSource;
import java.security.cert.X509Certificate;

/** Builds the one {@link PAdESService} of the process (LLD 6.1, 6.2) with the names confirmed by AUG-R-1. */
public final class DssServiceFactory {
    private DssServiceFactory() {
    }

    public static PAdESService create(final Settings settings, final DataLoader loader) {
        CommonCertificateVerifier v = new CommonCertificateVerifier();

        CommonTrustedCertificateSource trusted = new CommonTrustedCertificateSource();
        for (X509Certificate c : PemFiles.certificates("AUGMENTER_TRUST_ROOTS_FILE", settings.trustRootsFile())) {
            trusted.addCertificate(new CertificateToken(c));
        }
        v.setTrustedCertSources(trusted);
        CommonCertificateSource adjunct = new CommonCertificateSource();
        for (X509Certificate c : PemFiles.certificates("AUGMENTER_TRUST_INTERMEDIATES_FILE", settings.trustIntermediatesFile())) {
            adjunct.addCertificate(new CertificateToken(c));
        }
        v.setAdjunctCertSources(adjunct);

        // No OCSP cache. Both sources read through the allowlist loader; the recorder sees every token.
        v.setOcspSource(RecordingSources.ocsp(new OnlineOCSPSource(loader)));
        v.setCrlSource(RecordingSources.crl(new OnlineCRLSource(loader)));
        v.setAIASource(null); // never fetch certificates from URLs inside a document
        v.setCheckRevocationForUntrustedChains(false);

        v.setAlertOnRevokedCertificate(new CapturingAlert(RequestContext.AlertKind.REVOKED));
        v.setAlertOnMissingRevocationData(new CapturingAlert(RequestContext.AlertKind.MISSING));
        v.setAlertOnInvalidTimestamp(new CapturingAlert(RequestContext.AlertKind.INVALID_TIMESTAMP));
        // Cannot throw: the Root CRL's thisUpdate precedes T (AUG-R-1 finding 2). Leaf freshness is the recorder's job.
        v.setAlertOnNoRevocationAfterBestSignatureTime(new SilentOnStatusAlert());
        v.setAlertOnUncoveredPOE(new SilentOnStatusAlert());

        PAdESService s = new PAdESService(v);
        s.setPdfObjFactory(new PdfBoxDefaultObjectFactory());
        // EU DSS 6.5.1 requires a TSPSource even for B-LT. This one fails: a request that needs it is a defect.
        s.setTspSource((TSPSource) (algo, digest) -> {
            throw new DSSException("no timestamp may be requested by the augmenter");
        });
        return s;
    }
}
