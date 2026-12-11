package ae.bcbpsolutions.platform.augmenter.testsupport;

import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.Date;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.AccessDescription;
import org.bouncycastle.asn1.x509.AuthorityInformationAccess;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.CRLDistPoint;
import org.bouncycastle.asn1.x509.DistributionPoint;
import org.bouncycastle.asn1.x509.DistributionPointName;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

/** Test CA mirroring Platform PKI: Root, Sealing Intermediate, TSA Intermediate, two leaves (LLD 7.1). */
public final class TestPki {
    public record Ident(KeyPair key, X509Certificate cert) {}

    public final Ident root, sealInt, tsaInt, sealLeaf, tsaLeaf;
    public final String base;
    private long serial = 1000;

    public TestPki(String base) throws Exception {
        this.base = base;
        root = make("CN=Test Platform Root", null, true, null, null, false);
        sealInt = make("CN=Test Sealing Intermediate", root, true, base + "/crl/root", null, false);
        tsaInt = make("CN=Test TSA Intermediate", root, true, base + "/crl/root", null, false);
        sealLeaf = make("CN=tenant-sealing-leaf", sealInt, false, null, base + "/ocsp/seal", false);
        tsaLeaf = make("CN=test-tsa-leaf", tsaInt, false, null, base + "/ocsp/tsa", true);
    }

    private Ident make(String dn, Ident issuer, boolean ca, String cdp, String ocsp, boolean tsa) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = g.generateKeyPair();
        X500Name subj = new X500Name(dn);
        X500Name iss = issuer == null ? subj : new X500Name(issuer.cert.getSubjectX500Principal().getName());
        Date nb = new Date(System.currentTimeMillis() - 3_600_000L);
        Date na = new Date(System.currentTimeMillis() + 365L * 86_400_000L);
        X509v3CertificateBuilder b = new JcaX509v3CertificateBuilder(iss, BigInteger.valueOf(serial++), nb, na, subj, kp.getPublic());
        JcaX509ExtensionUtils u = new JcaX509ExtensionUtils();
        b.addExtension(Extension.basicConstraints, true, new BasicConstraints(ca));
        b.addExtension(Extension.subjectKeyIdentifier, false, u.createSubjectKeyIdentifier(kp.getPublic()));
        if (issuer != null) {
            b.addExtension(Extension.authorityKeyIdentifier, false, u.createAuthorityKeyIdentifier(issuer.cert));
        }
        b.addExtension(Extension.keyUsage, true, new KeyUsage(ca ? KeyUsage.keyCertSign | KeyUsage.cRLSign
                : KeyUsage.digitalSignature | KeyUsage.nonRepudiation));
        if (cdp != null) {
            b.addExtension(Extension.cRLDistributionPoints, false, new CRLDistPoint(new DistributionPoint[] {
                new DistributionPoint(new DistributionPointName(new GeneralNames(
                        new GeneralName(GeneralName.uniformResourceIdentifier, cdp))), null, null)}));
        }
        if (ocsp != null) {
            b.addExtension(Extension.authorityInfoAccess, false, new AuthorityInformationAccess(
                    AccessDescription.id_ad_ocsp, new GeneralName(GeneralName.uniformResourceIdentifier, ocsp)));
        }
        if (tsa) {
            b.addExtension(Extension.extendedKeyUsage, true, new ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping));
        }
        PrivateKey signKey = issuer == null ? kp.getPrivate() : issuer.key.getPrivate();
        X509Certificate c = new JcaX509CertificateConverter().getCertificate(
                b.build(new JcaContentSignerBuilder("SHA256withECDSA").build(signKey)));
        return new Ident(kp, c);
    }

    /** A TLS server certificate (SAN 127.0.0.1) under a separate "server CA", mirroring OpenBao PKI behind its own TLS. */
    public static Ident tlsServer(final Ident ca) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = g.generateKeyPair();
        X500Name subj = new X500Name("CN=pki.test");
        X509v3CertificateBuilder b = new JcaX509v3CertificateBuilder(new X500Name(ca.cert.getSubjectX500Principal().getName()),
                BigInteger.valueOf(System.nanoTime()), new Date(System.currentTimeMillis() - 3_600_000L),
                new Date(System.currentTimeMillis() + 86_400_000L), subj, kp.getPublic());
        b.addExtension(Extension.subjectAlternativeName, false, new GeneralNames(new GeneralName(GeneralName.iPAddress, "127.0.0.1")));
        b.addExtension(Extension.extendedKeyUsage, false, new ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth));
        return new Ident(kp, new JcaX509CertificateConverter().getCertificate(
                b.build(new JcaContentSignerBuilder("SHA256withECDSA").build(ca.key.getPrivate()))));
    }

    public static String pem(java.security.cert.X509Certificate... certs) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (java.security.cert.X509Certificate c : certs) {
            sb.append("-----BEGIN CERTIFICATE-----\n")
              .append(java.util.Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(c.getEncoded()))
              .append("\n-----END CERTIFICATE-----\n");
        }
        return sb.toString();
    }
}
