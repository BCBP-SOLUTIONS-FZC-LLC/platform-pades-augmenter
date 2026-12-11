package ae.bcbpsolutions.platform.augmenter.extend;

import eu.europa.esig.dss.model.InMemoryDocument;
import eu.europa.esig.dss.model.x509.CertificateToken;
import eu.europa.esig.dss.pades.validation.PDFDocumentValidator;
import eu.europa.esig.dss.spi.signature.AdvancedSignature;
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier;
import eu.europa.esig.dss.spi.x509.tsp.TimestampToken;
import ae.bcbpsolutions.platform.augmenter.dss.CertKey;
import java.security.cert.CertPathBuilder;
import java.security.cert.CertStore;
import java.security.cert.CollectionCertStoreParameters;
import java.security.cert.PKIXBuilderParameters;
import java.security.cert.TrustAnchor;
import java.security.cert.X509CertSelector;
import java.security.cert.X509Certificate;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** LLD 5 steps 3 and 4: one signature, a signature timestamp, no DSS yet; reads T and the chains. */
public final class ShapeChecker {
    private final List<X509Certificate> roots;
    private final List<X509Certificate> intermediates;

    /** No chain check: for tests that exercise only the shape rules. */
    public ShapeChecker() {
        this(List.of(), List.of());
    }

    /**
     * With trust roots, every end-entity certificate in the signature and in the timestamp must chain to one of them at the
     * timestamp's time (LLD 5 step 4, 7.1: only chains to the Platform Root are extended). Revocation is not checked here.
     *
     * @param roots         the trust anchors; empty disables the check
     * @param intermediates certificates that may complete a chain besides those the document carries
     */
    public ShapeChecker(final List<X509Certificate> roots, final List<X509Certificate> intermediates) {
        this.roots = List.copyOf(roots);
        this.intermediates = List.copyOf(intermediates);
    }

    public Shape check(final byte[] pdf) {
        List<AdvancedSignature> sigs;
        PDFDocumentValidator v;
        try {
            v = new PDFDocumentValidator(new InMemoryDocument(pdf));
            CommonCertificateVerifier cv = new CommonCertificateVerifier();
            cv.setOcspSource(null);
            cv.setCrlSource(null);
            cv.setAIASource(null);
            v.setCertificateVerifier(cv); // parsing only: no network, no validation
            sigs = v.getSignatures();
        } catch (RuntimeException | StackOverflowError e) {
            throw ExtendException.badInput("bad_pdf", "the document is not a readable PDF");
        }
        if (sigs.size() != 1) {
            throw ExtendException.badInput("signature_count", "the document must contain exactly one signature");
        }
        AdvancedSignature sig = sigs.get(0);
        List<TimestampToken> tst;
        List<CertificateToken> sigCerts;
        try {
            tst = sig.getSignatureTimestamps();
            sigCerts = sig.getCertificateSource().getCertificates();
            if (tst.isEmpty()) {
                throw ExtendException.badInput("no_timestamp", "the signature has no signature timestamp");
            }
            if (!v.getDssDictionaries().isEmpty()) {
                throw ExtendException.badInput("dss_present", "the document already has a DSS");
            }
        } catch (ExtendException e) {
            throw e;
        } catch (RuntimeException | StackOverflowError e) {
            throw ExtendException.badInput("bad_pdf", "the document is not a readable PDF");
        }
        TimestampToken ts = tst.get(0);
        Set<String> signer = new HashSet<>();
        Set<String> tsa = new HashSet<>();
        Map<CertKey, String> byCert = new HashMap<>();
        Map<String, String> info = new HashMap<>();
        for (CertificateToken c : sigCerts) {
            signer.add(c.getDSSIdAsString());
            byCert.put(CertKey.of(c.getCertificate()), "signer");
            info.put(c.getDSSIdAsString(), describe(c));
        }
        for (CertificateToken c : ts.getCertificates()) {
            if (!signer.contains(c.getDSSIdAsString())) {
                tsa.add(c.getDSSIdAsString());
                byCert.putIfAbsent(CertKey.of(c.getCertificate()), "tsa");
                info.put(c.getDSSIdAsString(), describe(c));
            }
        }
        Set<String> leaves = new HashSet<>();
        for (CertificateToken c : sigCerts) {
            if (!c.isCA()) {
                leaves.add(c.getDSSIdAsString());
            }
        }
        for (CertificateToken c : ts.getCertificates()) {
            if (!c.isCA()) {
                leaves.add(c.getDSSIdAsString());
            }
        }
        if (!roots.isEmpty()) {
            List<CertificateToken> pool = new java.util.ArrayList<>(sigCerts);
            pool.addAll(ts.getCertificates());
            requireTrustedChains(pool, ts.getGenerationTime());
        }
        return new Shape(ts.getGenerationTime(), Set.copyOf(signer), Set.copyOf(tsa), Set.copyOf(leaves), Map.copyOf(byCert), Map.copyOf(info));
    }

    /** Each end-entity certificate must build a path to a trust root, valid at {@code at}. Failure is the document's fault. */
    private void requireTrustedChains(final List<CertificateToken> certs, final Date at) {
        try {
            Set<TrustAnchor> anchors = new HashSet<>();
            for (X509Certificate r : roots) {
                anchors.add(new TrustAnchor(r, null));
            }
            List<X509Certificate> pool = new java.util.ArrayList<>(intermediates);
            for (CertificateToken c : certs) {
                pool.add(c.getCertificate());
            }
            CertStore store = CertStore.getInstance("Collection", new CollectionCertStoreParameters(pool));
            for (CertificateToken c : certs) {
                if (c.isCA()) {
                    continue;
                }
                X509CertSelector sel = new X509CertSelector();
                sel.setCertificate(c.getCertificate());
                PKIXBuilderParameters p = new PKIXBuilderParameters(anchors, sel);
                p.setRevocationEnabled(false);
                p.setDate(at);
                p.addCertStore(store);
                CertPathBuilder.getInstance("PKIX").build(p);
            }
        } catch (java.security.GeneralSecurityException | RuntimeException e) {
            throw ExtendException.badInput("bad_pdf", "the signer or timestamp certificate does not chain to the Platform Root");
        }
    }

    private static String describe(final CertificateToken c) {
        return "serial=" + c.getSerialNumber().toString(16) + " issuer=" + c.getIssuerX500Principal().getName();
    }
}
