package spike;

import eu.europa.esig.dss.alert.ExceptionOnStatusAlert;
import eu.europa.esig.dss.alert.StatusAlert;
import eu.europa.esig.dss.alert.status.Status;
import eu.europa.esig.dss.enumerations.DigestAlgorithm;
import eu.europa.esig.dss.enumerations.SignatureAlgorithm;
import eu.europa.esig.dss.enumerations.SignatureLevel;
import eu.europa.esig.dss.model.*;
import eu.europa.esig.dss.model.x509.CertificateToken;
import eu.europa.esig.dss.pades.PAdESSignatureParameters;
import eu.europa.esig.dss.pades.signature.PAdESService;
import eu.europa.esig.dss.pades.validation.PDFDocumentValidator;
import eu.europa.esig.dss.pdf.IPdfObjFactory;
import eu.europa.esig.dss.pdf.pdfbox.PdfBoxDefaultObjectFactory;
import eu.europa.esig.dss.pdf.pdfbox.PdfBoxNativeObjectFactory;
import eu.europa.esig.dss.service.crl.OnlineCRLSource;
import eu.europa.esig.dss.service.http.commons.CommonsDataLoader;
import eu.europa.esig.dss.service.http.commons.OCSPDataLoader;
import eu.europa.esig.dss.service.ocsp.OnlineOCSPSource;
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier;
import eu.europa.esig.dss.spi.x509.CommonCertificateSource;
import eu.europa.esig.dss.spi.x509.CommonTrustedCertificateSource;
import eu.europa.esig.dss.spi.x509.tsp.TSPSource;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.*;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.cert.jcajce.JcaCertStore;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoGeneratorBuilder;
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder;
import org.bouncycastle.tsp.*;

/** AUG-R-1 spike (LLD 16). Compile-checks every name of LLD 6, exercises each alert, threads, temp files, output capture. */
public final class Spike {
    static final int PORT = 18091;

    /** The alert the service would use: stock ExceptionOnStatusAlert, plus a record of the Status it saw (AUG-OQ-8). */
    static final class Capturing extends ExceptionOnStatusAlert {
        final String name;
        final List<Status> seen = new CopyOnWriteArrayList<>();
        Capturing(String name) { this.name = name; }
        @Override public void alert(Status s) {
            seen.add(s);
            super.alert(s);
        }
    }

    record Alerts(Capturing revoked, Capturing missing, Capturing noRevAfter, Capturing invalidTs, Capturing uncoveredPoe,
            Capturing expired) {
        Alerts() { this(new Capturing("revoked"), new Capturing("missing"), new Capturing("noRevAfterBST"),
                new Capturing("invalidTimestamp"), new Capturing("uncoveredPOE"), new Capturing("expired")); }
    }

    /** LLD 6.1, 6.2 wiring with the real 6.5.1 names. */
    static PAdESService service(IPdfObjFactory factory, X509Certificate root, List<X509Certificate> inters, Alerts a,
            DataLoaderPair dl, Recorder rec) throws Exception {
        CommonCertificateVerifier v = new CommonCertificateVerifier();
        CommonTrustedCertificateSource trusted = new CommonTrustedCertificateSource();
        trusted.addCertificate(new CertificateToken(root));
        v.setTrustedCertSources(trusted);
        CommonCertificateSource adjunct = new CommonCertificateSource();
        for (X509Certificate c : inters) adjunct.addCertificate(new CertificateToken(c));
        v.setAdjunctCertSources(adjunct);
        OnlineOCSPSource ocsp = new OnlineOCSPSource(dl.ocsp);          // no cache: no CachedOCSP wrapper
        OnlineCRLSource crl = new OnlineCRLSource(dl.crl);
        v.setOcspSource(rec.wrap(ocsp));
        v.setCrlSource(rec.wrap(crl));
        v.setAIASource(null);                                           // AIA fetching disabled
        v.setCheckRevocationForUntrustedChains(false);
        v.setAlertOnRevokedCertificate(a.revoked);
        v.setAlertOnMissingRevocationData(a.missing);
        String mode = System.getProperty("alertmode", "B");
        // A: uncoveredPOE silent, noRevocationAfterBestSignatureTime throws. B: both silent. C: both throw (first run).
        v.setAlertOnNoRevocationAfterBestSignatureTime(mode.equals("B") ? new eu.europa.esig.dss.alert.SilentOnStatusAlert() : a.noRevAfter);
        v.setAlertOnInvalidTimestamp(a.invalidTs);
        v.setAlertOnUncoveredPOE(mode.equals("C") ? a.uncoveredPoe : new eu.europa.esig.dss.alert.SilentOnStatusAlert());
        v.setAlertOnExpiredCertificate(a.expired);
        PAdESService s = new PAdESService(v);
        s.setPdfObjFactory(factory);
        // Finding B: PAdESLevelBaselineT needs a TSPSource even for B-LT. Deliberately failing one.
        s.setTspSource((TSPSource) (d, b) -> { throw new DSSException("TSP not allowed in the augmenter"); });
        return s;
    }

    record DataLoaderPair(eu.europa.esig.dss.spi.client.http.DataLoader ocsp, eu.europa.esig.dss.spi.client.http.DataLoader crl) {
        static DataLoaderPair plain(int connectMs, int readMs) {
            OCSPDataLoader o = new OCSPDataLoader();
            o.setTimeoutConnection(connectMs); o.setTimeoutSocket(readMs); o.setTimeoutResponse(readMs); o.setRedirectsEnabled(false);
            CommonsDataLoader c = new CommonsDataLoader();
            c.setTimeoutConnection(connectMs); c.setTimeoutSocket(readMs); c.setTimeoutResponse(readMs); c.setRedirectsEnabled(false);
            return new DataLoaderPair(o, c);
        }
    }

    static PAdESSignatureParameters ltParams() {
        PAdESSignatureParameters p = new PAdESSignatureParameters();
        p.setSignatureLevel(SignatureLevel.PAdES_BASELINE_LT);
        p.setIncludeVRIDictionary(true);
        return p;
    }

    // ---- B-T generation (self-contained, DSS-signed) ----
    static byte[] blankPdf() throws Exception {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream o = new ByteArrayOutputStream()) {
            d.addPage(new PDPage());
            d.save(o);
            return o.toByteArray();
        }
    }

    static byte[] makeBT(TestPki pki, byte[] pdf) throws Exception {
        TSPSource tsa = (algo, digest) -> {
            try {
                TimeStampRequestGenerator rg = new TimeStampRequestGenerator();
                rg.setCertReq(true);
                TimeStampRequest req = rg.generate(new ASN1ObjectIdentifier(algo.getOid()), digest);
                TimeStampTokenGenerator g = new TimeStampTokenGenerator(
                        new JcaSimpleSignerInfoGeneratorBuilder().build("SHA256withECDSA", pki.tsaLeaf.key().getPrivate(), pki.tsaLeaf.cert()),
                        new JcaDigestCalculatorProviderBuilder().build().get(
                                new org.bouncycastle.asn1.x509.AlgorithmIdentifier(org.bouncycastle.asn1.nist.NISTObjectIdentifiers.id_sha256)),
                        new ASN1ObjectIdentifier("1.2.3.4.5"));
                g.addCertificates(new JcaCertStore(List.of(pki.tsaLeaf.cert(), pki.tsaInt.cert())));
                TimeStampToken tok = g.generate(req, java.math.BigInteger.valueOf(System.nanoTime()), new Date());
                tok.validate(new org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder().build(pki.tsaLeaf.cert()));
                System.out.println("  [bc] sid=" + tok.getSID().getIssuer() + "#" + tok.getSID().getSerialNumber() + " certs=" + tok.getCertificates().getMatches(null).size()
                        + " signedAttrs=" + tok.getSignedAttributes().toHashtable().keySet() + " tsaCertSerial=" + pki.tsaLeaf.cert().getSerialNumber());
                System.out.println("  [bc] token self-validates; bcprov=" + org.bouncycastle.jce.provider.BouncyCastleProvider.PROVIDER_NAME
                        + " " + new org.bouncycastle.jce.provider.BouncyCastleProvider().getVersionStr());
                return new TimestampBinary(tok.getEncoded());
            } catch (Exception e) {
                throw new DSSException(e);
            }
        };
        PAdESService s = new PAdESService(new CommonCertificateVerifier());
        s.setTspSource(tsa);
        PAdESSignatureParameters p = new PAdESSignatureParameters();
        p.setSignatureLevel(SignatureLevel.PAdES_BASELINE_T);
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
            if (System.getProperty("debugbt") != null) {
                PDFDocumentValidator dv = new PDFDocumentValidator(new InMemoryDocument(o.toByteArray()));
                dv.setCertificateVerifier(new CommonCertificateVerifier());
                var dd = dv.validateDocument().getDiagnosticData();
                for (var ts : dd.getTimestampList()) {
                    System.out.println("  [dbg] ts intact=" + ts.isSignatureIntact() + " valid=" + ts.isSignatureValid()
                            + " imprintIntact=" + ts.isMessageImprintDataIntact()
                            + " found=" + ts.isMessageImprintDataFound() + " signedby=" + (ts.getSigningCertificate() == null ? null : ts.getSigningCertificate().getReadableCertificateName()));
                }
                for (var sg : dd.getSignatures()) {
                    System.out.println("  [dbg] sig intact=" + sg.isSignatureIntact());
                }
            }
            return o.toByteArray();
        }
    }

    // ---- reporting ----
    static String chain(Throwable t) {
        StringBuilder sb = new StringBuilder();
        for (Throwable c = t; c != null; c = c.getCause()) {
            String m = String.valueOf(c.getMessage()).replaceAll("\\s+", " ");
            sb.append(c.getClass().getName()).append(": ").append(m.length() > 380 ? m.substring(0, 380) + "…" : m).append(" <- ");
            if (c.getCause() == c) break;
        }
        return sb.toString();
    }

    static String ids(Alerts a) {
        StringBuilder sb = new StringBuilder();
        for (Capturing c : List.of(a.revoked, a.missing, a.noRevAfter, a.invalidTs, a.uncoveredPoe, a.expired)) {
            for (Status s : c.seen) {
                sb.append("\n      alert[").append(c.name).append("] relatedObjectIds=").append(s.getRelatedObjectIds())
                  .append(" msg=").append(s.getMessage() == null ? null : s.getMessage().replaceAll("\\s+", " ").substring(0,
                          Math.min(220, s.getMessage().replaceAll("\\s+", " ").length())));
            }
        }
        return sb.toString();
    }

    /** T: generation time of the signature timestamp, read the way the service's shape check will (LLD 5 step 4). */
    static Date signatureTime(byte[] bt) {
        PDFDocumentValidator v = new PDFDocumentValidator(new InMemoryDocument(bt));
        v.setCertificateVerifier(new CommonCertificateVerifier());
        var sig = v.getSignatures().get(0);
        return sig.getSignatureTimestamps().get(0).getGenerationTime();
    }

    static String dssId(X509Certificate c) { return new CertificateToken(c).getDSSIdAsString(); }

    static byte[] bytes(DSSDocument d) throws Exception {
        try (ByteArrayOutputStream o = new ByteArrayOutputStream()) { d.writeTo(o); return o.toByteArray(); }
    }

    static String summarise(byte[] bt, byte[] lt) {
        boolean prefix = lt.length > bt.length && Arrays.equals(bt, Arrays.copyOf(lt, bt.length));
        PDFDocumentValidator v = new PDFDocumentValidator(new InMemoryDocument(lt));
        var dss = v.getDssDictionaries();
        String d = dss.isEmpty() ? "no DSS" : "certs=" + dss.get(dss.size() - 1).getCERTs().size() + " ocsps="
                + dss.get(dss.size() - 1).getOCSPs().size() + " crls=" + dss.get(dss.size() - 1).getCRLs().size()
                + " vri=" + dss.get(dss.size() - 1).getVRIs().size();
        return "OK prefix=" + prefix + " update=" + (lt.length - bt.length) + "B " + d;
    }

    // ---- watch temp dir ----
    static final Set<String> tmpSeen = ConcurrentHashMap.newKeySet();
    static volatile boolean watching = true;

    static void watchTmp() {
        Path t = Path.of(System.getProperty("java.io.tmpdir"));
        Thread th = new Thread(() -> {
            while (watching) {
                try (var s = Files.walk(t)) { s.filter(p -> !p.equals(t)).forEach(p -> tmpSeen.add(t.relativize(p).toString())); } catch (Exception ignored) { }
                try { Thread.sleep(1); } catch (InterruptedException e) { return; }
            }
        });
        th.setDaemon(true);
        th.start();
    }

    public static void main(String[] args) throws Exception {
        try { run(args); } catch (Throwable t) { t.printStackTrace(); System.exit(1); }
    }

    static void run(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("external")) { external(args); return; }
        String factoryName = System.getProperty("factory", "default");
        IPdfObjFactory factory = factoryName.equals("native") ? new PdfBoxNativeObjectFactory() : new PdfBoxDefaultObjectFactory();
        System.out.println("== java " + System.getProperty("java.version") + ", factory=" + factory.getClass().getName()
                + ", tmpdir=" + System.getProperty("java.io.tmpdir"));
        watchTmp();
        TestPki pki = new TestPki("http://127.0.0.1:" + PORT);
        PkiServer srv = new PkiServer(pki, PORT);
        byte[] bt = makeBT(pki, blankPdf());
        System.out.println("B-T input: " + bt.length + " bytes");
        List<X509Certificate> inters = List.of(pki.sealInt.cert(), pki.tsaInt.cert());
        Files.write(Path.of("/o/bt-self.pdf"), bt);

        record Case(String name, Runnable setup) {}
        List<Case> cases = List.of(
            new Case("success", () -> {}),
            new Case("revoked signer leaf (OCSP)", () -> srv.ocsp.put("seal", PkiServer.Ocsp.REVOKED)),
            new Case("revoked TSA leaf (OCSP)", () -> srv.ocsp.put("tsa", PkiServer.Ocsp.REVOKED)),
            new Case("unknown signer leaf (OCSP)", () -> srv.ocsp.put("seal", PkiServer.Ocsp.UNKNOWN)),
            new Case("unknown TSA leaf (OCSP)", () -> srv.ocsp.put("tsa", PkiServer.Ocsp.UNKNOWN)),
            new Case("OCSP responder down (signer)", () -> srv.ocsp.put("seal", PkiServer.Ocsp.DOWN)),
            new Case("OCSP responder down (TSA)", () -> srv.ocsp.put("tsa", PkiServer.Ocsp.DOWN)),
            new Case("OCSP producedAt < T (signer, 10 min old)", () -> srv.ocsp.put("seal", PkiServer.Ocsp.STALE)),
            new Case("OCSP SHA-1 signed (signer)", () -> srv.ocsp.put("seal", PkiServer.Ocsp.SHA1)),
            new Case("CRL expired", () -> srv.crl = PkiServer.Crl.EXPIRED),
            new Case("CRL endpoint down", () -> srv.crl = PkiServer.Crl.DOWN),
            new Case("Sealing Intermediate revoked in Root CRL", () -> srv.crl = PkiServer.Crl.REVOKE_SEAL_INT),
            new Case("TSA Intermediate revoked in Root CRL", () -> srv.crl = PkiServer.Crl.REVOKE_TSA_INT));

        System.out.println("signer chain ids: leaf=" + dssId(pki.sealLeaf.cert()) + " int=" + dssId(pki.sealInt.cert()));
        System.out.println("tsa chain ids:    leaf=" + dssId(pki.tsaLeaf.cert()) + " int=" + dssId(pki.tsaInt.cert()));
        Set<String> signerIds = Set.of(dssId(pki.sealLeaf.cert()), dssId(pki.sealInt.cert()));
        Set<String> tsaIds = Set.of(dssId(pki.tsaLeaf.cert()), dssId(pki.tsaInt.cert()));
        Map<java.math.BigInteger, String> chainBySerial = Map.of(
                pki.sealLeaf.cert().getSerialNumber(), "signer", pki.sealInt.cert().getSerialNumber(), "signer",
                pki.tsaLeaf.cert().getSerialNumber(), "tsa", pki.tsaInt.cert().getSerialNumber(), "tsa");
        int i = 0;
        for (Case c : cases) {
            srv.reset();
            c.setup.run();
            Alerts a = new Alerts();
            Recorder rec = new Recorder();
            long t0 = System.nanoTime();
            try {
                PAdESService s = service(factory, pki.root.cert(), inters, a, DataLoaderPair.plain(500, 800), rec);
                byte[] lt = bytes(s.extendDocument(new InMemoryDocument(bt), ltParams()));
                String r = summarise(bt, lt);
                String vd = rec.verdict(signatureTime(bt), signerIds, tsaIds, chainBySerial);
                r += "  | RECORDER VERDICT: " + (vd == null ? "accept" : vd);
                if (c.name.equals("success")) Files.write(Path.of("/o/lt-self-" + factoryName + ".pdf"), lt);
                System.out.println(String.format("[%02d] %s -> %s (%d ms)", ++i, c.name, r, (System.nanoTime() - t0) / 1_000_000));
                System.out.println("      recorded: " + rec.recs);
            } catch (Throwable e) {
                System.out.println(String.format("[%02d] %s -> THROWN %s (%d ms)", ++i, c.name, chain(e), (System.nanoTime() - t0) / 1_000_000));
                System.out.println("      recorded: " + rec.recs);
                System.out.println("      RECORDER VERDICT (on throw): " + rec.verdict(signatureTime(bt), signerIds, tsaIds, chainBySerial));
            }
        }

        // 3. thread safety: one PAdESService, concurrent extendDocument
        srv.reset();
        PAdESService shared = service(factory, pki.root.cert(), inters, new Alerts(), DataLoaderPair.plain(500, 2000), new Recorder());
        int threads = 16, per = 8;
        ExecutorService ex = Executors.newFixedThreadPool(threads);
        List<Future<String>> fs = new ArrayList<>();
        byte[] bt2 = makeBT(pki, blankPdf());
        for (int k = 0; k < threads * per; k++) {
            final byte[] in = (k % 2 == 0) ? bt : bt2;
            fs.add(ex.submit(() -> {
                try {
                    byte[] lt = bytes(shared.extendDocument(new InMemoryDocument(in), ltParams()));
                    return summarise(in, lt).replaceAll("update=\\d+B ", "");
                } catch (Throwable e) { return "ERR " + chain(e); }
            }));
        }
        Map<String, Integer> hist = new TreeMap<>();
        for (Future<String> f : fs) hist.merge(f.get(), 1, Integer::sum);
        ex.shutdown();
        System.out.println("== concurrency: " + threads + " threads x " + per + " calls on ONE PAdESService: " + hist);

        watching = false;
        Thread.sleep(50);
        System.out.println("== temp files seen under " + System.getProperty("java.io.tmpdir") + ": " + (tmpSeen.isEmpty() ? "none" : tmpSeen));
        srv.stop();
        System.exit(0);
    }

    /** Capture mode: B-T made by platform-sealing's pdfsign generator, its PKI over HTTP (finding 5). */
    static void external(String[] a) throws Exception {
        // args: external <bt.pdf> <pki.pem> <out.pdf>
        byte[] bt = Files.readAllBytes(Path.of(a[1]));
        List<X509Certificate> certs = new ArrayList<>();
        for (var c : CertificateFactory.getInstance("X.509").generateCertificates(new ByteArrayInputStream(Files.readAllBytes(Path.of(a[2]))))) certs.add((X509Certificate) c);
        X509Certificate root = certs.stream().filter(c -> c.getSubjectX500Principal().equals(c.getIssuerX500Principal())).findFirst().orElseThrow();
        List<X509Certificate> inters = certs.stream().filter(c -> c != root && c.getBasicConstraints() >= 0).toList();
        IPdfObjFactory f = System.getProperty("factory", "default").equals("native") ? new PdfBoxNativeObjectFactory() : new PdfBoxDefaultObjectFactory();
        PAdESService s = service(f, root, inters, new Alerts(), DataLoaderPair.plain(1000, 3000), new Recorder());
        byte[] lt = bytes(s.extendDocument(new InMemoryDocument(bt), ltParams()));
        Files.write(Path.of(a[3]), lt);
        System.out.println(f.getClass().getSimpleName() + ": " + summarise(bt, lt));
    }
}
