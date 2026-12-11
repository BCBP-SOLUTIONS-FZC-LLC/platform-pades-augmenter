package ae.bcbpsolutions.platform.augmenter.extend;

import eu.europa.esig.dss.model.InMemoryDocument;
import eu.europa.esig.dss.model.x509.CertificateToken;
import eu.europa.esig.dss.pades.validation.PDFDocumentValidator;
import eu.europa.esig.dss.spi.signature.AdvancedSignature;
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier;
import eu.europa.esig.dss.spi.x509.tsp.TimestampToken;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** LLD 5 steps 3 and 4: one signature, a signature timestamp, no DSS yet; reads T and the chains. */
public final class ShapeChecker {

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
        Map<BigInteger, String> bySerial = new HashMap<>();
        Map<String, String> info = new HashMap<>();
        for (CertificateToken c : sigCerts) {
            signer.add(c.getDSSIdAsString());
            bySerial.put(c.getSerialNumber(), "signer");
            info.put(c.getDSSIdAsString(), describe(c));
        }
        for (CertificateToken c : ts.getCertificates()) {
            if (!signer.contains(c.getDSSIdAsString())) {
                tsa.add(c.getDSSIdAsString());
                bySerial.putIfAbsent(c.getSerialNumber(), "tsa");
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
        return new Shape(ts.getGenerationTime(), Set.copyOf(signer), Set.copyOf(tsa), Set.copyOf(leaves), Map.copyOf(bySerial), Map.copyOf(info));
    }

    private static String describe(final CertificateToken c) {
        return "serial=" + c.getSerialNumber().toString(16) + " issuer=" + c.getIssuerX500Principal().getName();
    }
}
