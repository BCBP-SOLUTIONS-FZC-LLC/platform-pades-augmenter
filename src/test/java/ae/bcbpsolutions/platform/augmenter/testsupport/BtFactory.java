package ae.bcbpsolutions.platform.augmenter.testsupport;

import eu.europa.esig.dss.enumerations.DigestAlgorithm;
import eu.europa.esig.dss.enumerations.SignatureAlgorithm;
import eu.europa.esig.dss.enumerations.SignatureLevel;
import eu.europa.esig.dss.model.DSSDocument;
import eu.europa.esig.dss.model.DSSException;
import eu.europa.esig.dss.model.InMemoryDocument;
import eu.europa.esig.dss.model.SignatureValue;
import eu.europa.esig.dss.model.TimestampBinary;
import eu.europa.esig.dss.model.ToBeSigned;
import eu.europa.esig.dss.model.x509.CertificateToken;
import eu.europa.esig.dss.pades.PAdESSignatureParameters;
import eu.europa.esig.dss.pades.signature.PAdESService;
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier;
import eu.europa.esig.dss.spi.x509.tsp.TSPSource;
import java.io.ByteArrayOutputStream;
import java.security.Signature;
import java.util.Date;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.cert.jcajce.JcaCertStore;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoGeneratorBuilder;
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder;
import org.bouncycastle.tsp.TimeStampRequest;
import org.bouncycastle.tsp.TimeStampRequestGenerator;
import org.bouncycastle.tsp.TimeStampToken;
import org.bouncycastle.tsp.TimeStampTokenGenerator;

/** Makes PDFs and PAdES-B-B / B-T signatures with the test PKI (DSS signing, BouncyCastle test TSA). */
public final class BtFactory {
    private BtFactory() {
    }

    /** An unsigned one-page PDF whose Info title carries the marker (stored uncompressed, so it is greppable). */
    public static byte[] pdf(final String marker) throws Exception {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream o = new ByteArrayOutputStream()) {
            d.addPage(new PDPage());
            PDDocumentInformation info = new PDDocumentInformation();
            info.setTitle(marker);
            d.setDocumentInformation(info);
            d.save(o, org.apache.pdfbox.pdfwriter.compress.CompressParameters.NO_COMPRESSION); // marker stays greppable
            return o.toByteArray();
        }
    }

    public static byte[] signBT(final TestPki pki, final byte[] pdf) throws Exception {
        return sign(pki, pdf, SignatureLevel.PAdES_BASELINE_T);
    }

    public static byte[] signBB(final TestPki pki, final byte[] pdf) throws Exception {
        return sign(pki, pdf, SignatureLevel.PAdES_BASELINE_B);
    }

    public static byte[] sign(final TestPki pki, final byte[] pdf, final SignatureLevel level) throws Exception {
        TSPSource tsa = (algo, digest) -> {
            try {
                TimeStampRequestGenerator rg = new TimeStampRequestGenerator();
                rg.setCertReq(true);
                TimeStampRequest req = rg.generate(new ASN1ObjectIdentifier(algo.getOid()), digest);
                TimeStampTokenGenerator g = new TimeStampTokenGenerator(
                        new JcaSimpleSignerInfoGeneratorBuilder().build("SHA256withECDSA", pki.tsaLeaf.key().getPrivate(), pki.tsaLeaf.cert()),
                        new JcaDigestCalculatorProviderBuilder().build().get(new org.bouncycastle.asn1.x509.AlgorithmIdentifier(
                                org.bouncycastle.asn1.nist.NISTObjectIdentifiers.id_sha256)),
                        new ASN1ObjectIdentifier("1.2.3.4.5"));
                g.addCertificates(new JcaCertStore(List.of(pki.tsaLeaf.cert(), pki.tsaInt.cert())));
                TimeStampToken tok = g.generate(req, java.math.BigInteger.valueOf(System.nanoTime()), new Date());
                return new TimestampBinary(tok.getEncoded());
            } catch (Exception e) {
                throw new DSSException(e);
            }
        };
        PAdESService s = new PAdESService(new CommonCertificateVerifier());
        s.setTspSource(tsa);
        PAdESSignatureParameters p = new PAdESSignatureParameters();
        p.setSignatureLevel(level);
        p.setDigestAlgorithm(DigestAlgorithm.SHA256);
        p.setSigningCertificate(new CertificateToken(pki.sealLeaf.cert()));
        p.setCertificateChain(new CertificateToken(pki.sealInt.cert()), new CertificateToken(pki.root.cert()));
        DSSDocument in = new InMemoryDocument(pdf);
        ToBeSigned tbs = s.getDataToSign(in, p);
        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initSign(pki.sealLeaf.key().getPrivate());
        sig.update(tbs.getBytes());
        SignatureValue sv = new SignatureValue(SignatureAlgorithm.ECDSA_SHA256, sig.sign());
        try (ByteArrayOutputStream o = new ByteArrayOutputStream()) {
            s.signDocument(in, p, sv).writeTo(o);
            return o.toByteArray();
        }
    }
}
