package ae.bcbpsolutions.platform.augmenter.testsupport;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Date;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.CRLReason;
import org.bouncycastle.cert.X509v2CRLBuilder;
import org.bouncycastle.cert.ocsp.BasicOCSPRespBuilder;
import org.bouncycastle.cert.ocsp.CertificateStatus;
import org.bouncycastle.cert.ocsp.OCSPReq;
import org.bouncycastle.cert.ocsp.OCSPRespBuilder;
import org.bouncycastle.cert.ocsp.Req;
import org.bouncycastle.cert.ocsp.RespID;
import org.bouncycastle.cert.ocsp.RevokedStatus;
import org.bouncycastle.cert.ocsp.UnknownStatus;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

/** Fault-injectable OCSP responders and Root CRL server (LLD 15.2). Modes are switched per endpoint. */
public final class PkiServer {
    public enum Ocsp { GOOD, REVOKED, UNKNOWN, DOWN, STALE, SHA1 }
    public enum Crl { GOOD, EXPIRED, DOWN, REVOKE_SEAL_INT, REVOKE_TSA_INT }

    public final ConcurrentHashMap<String, Ocsp> ocsp = new ConcurrentHashMap<>();
    public volatile Crl crl = Crl.GOOD;
    public volatile long delayMillis;
    public final java.util.concurrent.atomic.AtomicInteger ocspHits = new java.util.concurrent.atomic.AtomicInteger();
    public final java.util.concurrent.atomic.AtomicInteger crlHits = new java.util.concurrent.atomic.AtomicInteger();
    private final HttpServer srv;
    private final TestPki pki;
    private int boundPort;

    public PkiServer(TestPki pki, int port) throws IOException {
        this(pki, port, null);
    }

    /** With a TLS context the server is https, like OpenBao PKI behind its own TLS. */
    public PkiServer(TestPki pki, int port, javax.net.ssl.SSLContext tls) throws IOException {
        this.pki = pki;
        this.boundPort = port;
        reset();
        if (tls == null) {
            srv = HttpServer.create(new InetSocketAddress(port), 0);
        } else {
            com.sun.net.httpserver.HttpsServer h = com.sun.net.httpserver.HttpsServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            h.setHttpsConfigurator(new com.sun.net.httpserver.HttpsConfigurator(tls));
            srv = h;
        }
        srv.setExecutor(Executors.newFixedThreadPool(8));
        srv.createContext("/ocsp/seal", x -> ocsp(x, "seal", pki.sealInt));
        srv.createContext("/ocsp/tsa", x -> ocsp(x, "tsa", pki.tsaInt));
        srv.createContext("/crl/root", this::crl);
        srv.start();
    }

    public int port() {
        return boundPort;
    }

    public void reset() {
        ocsp.put("seal", Ocsp.GOOD);
        ocsp.put("tsa", Ocsp.GOOD);
        crl = Crl.GOOD;
    }

    public void stop() {
        srv.stop(0);
    }

    private void sleep() {
        try {
            if (delayMillis > 0) {
                Thread.sleep(delayMillis);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static int freePort() throws IOException {
        try (java.net.ServerSocket s = new java.net.ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private void ocsp(com.sun.net.httpserver.HttpExchange x, String name, TestPki.Ident issuer) throws IOException {
        ocspHits.incrementAndGet();
        sleep();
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
        sleep();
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
