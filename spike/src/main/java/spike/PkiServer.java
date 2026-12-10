package spike;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.security.cert.X509Certificate;
import java.util.Date;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.CRLReason;
import org.bouncycastle.cert.X509CRLHolder;
import org.bouncycastle.cert.X509v2CRLBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CRLConverter;
import org.bouncycastle.cert.jcajce.JcaX509CertificateHolder;
import org.bouncycastle.cert.ocsp.*;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

/** Fault-injectable OCSP responders and Root CRL server (LLD 15.2). Modes are switched per endpoint. */
final class PkiServer {
    enum Ocsp { GOOD, REVOKED, UNKNOWN, DOWN, STALE, SHA1 }
    enum Crl { GOOD, EXPIRED, DOWN, REVOKE_SEAL_INT, REVOKE_TSA_INT }

    final ConcurrentHashMap<String, Ocsp> ocsp = new ConcurrentHashMap<>();
    volatile Crl crl = Crl.GOOD;
    final java.util.concurrent.atomic.AtomicInteger ocspHits = new java.util.concurrent.atomic.AtomicInteger();
    final java.util.concurrent.atomic.AtomicInteger crlHits = new java.util.concurrent.atomic.AtomicInteger();
    private final HttpServer srv;
    private final TestPki pki;

    PkiServer(TestPki pki, int port) throws IOException {
        this.pki = pki;
        reset();
        srv = HttpServer.create(new InetSocketAddress(port), 0);
        srv.setExecutor(Executors.newFixedThreadPool(8));
        srv.createContext("/ocsp/seal", x -> ocsp(x, "seal", pki.sealInt));
        srv.createContext("/ocsp/tsa", x -> ocsp(x, "tsa", pki.tsaInt));
        srv.createContext("/crl/root", this::crl);
        srv.start();
    }

    void reset() {
        ocsp.put("seal", Ocsp.GOOD);
        ocsp.put("tsa", Ocsp.GOOD);
        crl = Crl.GOOD;
    }

    void stop() {
        srv.stop(0);
    }

    private void ocsp(com.sun.net.httpserver.HttpExchange x, String name, TestPki.Ident issuer) throws IOException {
        ocspHits.incrementAndGet();
        try {
            Ocsp mode = ocsp.get(name);
            byte[] body = x.getRequestBody().readAllBytes();
            if (mode == Ocsp.DOWN) {
                x.sendResponseHeaders(500, -1);
                return;
            }
            OCSPReq req = new OCSPReq(body);
            Date produced = mode == Ocsp.STALE ? new Date(System.currentTimeMillis() - 600_000L) : new Date();
            BasicOCSPRespBuilder b = new BasicOCSPRespBuilder(new RespID(
                    new X500Name(issuer.cert().getSubjectX500Principal().getName())));
            for (Req r : req.getRequestList()) {
                CertificateStatus st = switch (mode) {
                    case REVOKED -> new RevokedStatus(new Date(System.currentTimeMillis() - 60_000L), CRLReason.keyCompromise);
                    case UNKNOWN -> new UnknownStatus();
                    default -> CertificateStatus.GOOD;
                };
                b.addResponse(r.getCertID(), st, produced, (Date) null);
            }
            String alg = mode == Ocsp.SHA1 ? "SHA1withECDSA" : "SHA256withECDSA";
            ContentSigner cs = new JcaContentSignerBuilder(alg).build(issuer.key().getPrivate());
            byte[] out = new OCSPRespBuilder().build(OCSPRespBuilder.SUCCESSFUL,
                    b.build(cs, new org.bouncycastle.cert.X509CertificateHolder[0], produced)).getEncoded();
            x.getResponseHeaders().set("Content-Type", "application/ocsp-response");
            x.sendResponseHeaders(200, out.length);
            x.getResponseBody().write(out);
        } catch (Exception e) {
            x.sendResponseHeaders(500, -1);
        } finally {
            x.close();
        }
    }

    private void crl(com.sun.net.httpserver.HttpExchange x) throws IOException {
        crlHits.incrementAndGet();
        try {
            Crl mode = crl;
            if (mode == Crl.DOWN) {
                x.sendResponseHeaders(500, -1);
                return;
            }
            long now = System.currentTimeMillis();
            Date thisU = new Date(now - (mode == Crl.EXPIRED ? 48 : 0) * 3_600_000L - 60_000L);
            Date nextU = new Date(now + (mode == Crl.EXPIRED ? -24 : 24) * 3_600_000L);
            X509v2CRLBuilder b = new X509v2CRLBuilder(new X500Name(pki.root.cert().getSubjectX500Principal().getName()), thisU);
            b.setNextUpdate(nextU);
            if (mode == Crl.REVOKE_SEAL_INT) {
                b.addCRLEntry(pki.sealInt.cert().getSerialNumber(), new Date(now - 60_000L), CRLReason.keyCompromise);
            }
            if (mode == Crl.REVOKE_TSA_INT) {
                b.addCRLEntry(pki.tsaInt.cert().getSerialNumber(), new Date(now - 60_000L), CRLReason.keyCompromise);
            }
            byte[] out = b.build(new JcaContentSignerBuilder("SHA256withECDSA").build(pki.root.key().getPrivate())).getEncoded();
            x.getResponseHeaders().set("Content-Type", "application/pkix-crl");
            x.sendResponseHeaders(200, out.length);
            x.getResponseBody().write(out);
        } catch (Exception e) {
            x.sendResponseHeaders(500, -1);
        } finally {
            x.close();
        }
    }
}
